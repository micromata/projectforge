# Lanes & Planes interface

ProjectForge pushes the active employees with their cost centers (Kost1), the cost units they may book on (Kost2)
and their creditor account to the travel management tool Lanes & Planes (L&P). This file collects the findings about the L&P API and the current state.

**No confidential data in this file:** no names of users or companies, no e-mail addresses, ids (invoice profiles,
users), cost center names or numbers of a real installation. Describe findings generically.

## Status

- Implemented: package `org.projectforge.business.lanesandplanes` (projectforge-business), disabled by default.
- Tested: unit tests (bookable Kost2 per user, patterns, general Kost1/Kost2, settings validation, JSON format, gzip) and
  a dry run against an anonymized database (see [Dry run findings](#dry-run-findings)).
- In use: the real push (`dryRun=false`) runs in production since December 2026.
- The questions to the L&P support are answered (see [Answers of the L&P support](#answers-of-the-lp-support)),
  follow-up questions are open (see [Open questions](#open-questions)).
- A new installation follows [Before the first real push](#before-the-first-real-push): keep the dry run until the
  comparison with the user export looks as expected.

## The L&P ExtAPI (user import)

Documentation: https://support.lanes-planes.com/hc/de/articles/31245986692370-Documentation-User-Import-via-ExtAPI

- `POST https://api.lanes-planes.com/ext/users`, JSON body `{"users": [...]}`, header
  `Authorization: Token token=<APIKEY>`; gzip (`Content-Encoding: gzip`) recommended. No GET/PUT/DELETE:
  checked again in October 2026, `GET`/`OPTIONS /ext/users` (also `/ext/users.json`, `/ext/v1/users`) answer 404
  with a valid, an invalid and without a token, so the route doesn't exist at all.
- API key: created by an L&P user in *User account → Personal settings → Create*. Shown only once, doesn't
  expire, revoked by deleting it. It belongs to that L&P account, so use an admin account that stays active (and
  is part of the push, see below).
- There is no test environment and no way to validate a payload without importing it.
- **Full replace:** every push contains the complete user list. **Users missing from the payload are
  deactivated** in L&P. Guest profiles and the service admin of L&P aren't touched by the import.
- **The e-mail address is the only key of a user**, the `ident` can't be used to match one. A changed e-mail has
  to be changed by hand in L&P before the next push; otherwise the old user is deactivated and a new one is
  created (with the default role). ProjectForge therefore sends the e-mail L&P knows, see
  [E-mails in L&P](#e-mails-in-lp).
- Processed asynchronously: the HTTP answer only says, whether the request was accepted (200, 400 malformed, 401
  token, 403 not allowed, 422 invalid data, 429 too many requests, 500). The result per user is shown in the
  *user import log* of the L&P company account.
- If a user with responsibilities (admin, manager, accountant, travel manager of others) is missing, the whole
  push fails and nothing is changed. A single invalid user without responsibilities fails alone ("failed" in the
  import log), the others are imported.
- Required per user: `first_name`, `last_name`, `email`, `accounting_invoice_profile_ids` (ids provided by L&P).
  Depending on the company settings `managers_emails`, `cost_centers` and `cost_units` may be required as well.
- Cost centers (`cost_centers`) and cost units (`cost_units`) only exist per user: lists of
  `{ident, name, valid_from?, valid_until?}`. They needn't be created in L&P beforehand.
- **A name may exist only once.** An existing cost center or cost unit (e.g. created by hand in L&P) is reused,
  if it is sent with its exact L&P name as both `ident` and `name`. A new `ident` with a name that already
  exists lets the import of every user with it fail. Deactivating or deleting the existing entry doesn't help:
  L&P checks deleted entries as well. Hence the existing names in the settings (see below).
- Fields sent empty (`[]`/`null`/`""`) clear the values maintained in L&P (for `roles`: the default role
  "Reisender" is set). Fields not sent at all are kept; new users get the default role.
- The API can't read users. The L&P company account offers a CSV download of the users instead.
- There is no API for the company-wide cost center list (*Company account → Settings & policies → Manage cost
  centers*): it can't be read, uploaded or deleted. Cost centers sent in the user import are created there
  implicitly. The list can only be maintained by hand (new, rename, delete, "assign all to all users", "remove all
  from all users"). Cost centers can have at most 102 characters (documented; existing entries in L&P may be longer).
- Numbers must be sent without dots, otherwise the DATEV export of L&P fails.

## What ProjectForge sends

| L&P field | Source |
|---|---|
| `ident` | `PFUserDO.id` |
| `first_name`, `last_name` | `PFUserDO`; employees without one of them are skipped (warning in the log) |
| `email` | The e-mail of the user in L&P (`userEmails` of the settings), otherwise `PFUserDO.email`, see [E-mails in L&P](#e-mails-in-lp). Employees without one are skipped, as are duplicate e-mails (case-insensitive) and employees with an e-mail of another user in `userEmails` (e.g. a former employee) or of an additional user: L&P would match them with that user |
| `personnel_number` | `EmployeeDO.staffNumber` (not sent if empty, see below) |
| `creditor_account` | Number of the account of the employee (`EmployeeDO.konto`, *creditor account* in the employee edit page), not sent if empty, see below |
| `cost_centers` | The general Kost1 (settings), the same for all users, `ident` = number without dots (`########`), `name` = number and description (`<number> <description>`). Not sent if no general Kost1 are configured (the cost centers maintained in L&P are kept then) |
| `cost_units` | The general Kost2 plus the bookable Kost2 matching the patterns, `ident` = number without dots (`########`), `name` = number, project and Kost2 type (`<number> <project> - <type>`, L&P convention; the description for a Kost2 without project) |

| `accounting_invoice_profile_ids` | Settings, the same for all users |

For a Kost1 or Kost2 whose number is in the existing names of the settings, `ident` and `name` are both the
existing L&P name (e.g. `50123401 Project - Travel costs`), so L&P reuses the entry.

`personnel_number` and `creditor_account` aren't sent, if empty in ProjectForge, so the
values maintained in L&P are kept (e.g. for employees whose creditor account isn't entered in ProjectForge yet).
The other side: a value removed in ProjectForge stays in L&P and has to be removed there by hand. This matters
for the creditor account in particular, as a stale one ends up in the DATEV export of L&P.

Names generated by ProjectForge have at most 102 characters; existing L&P names (see the settings) are sent as they are, whatever their length.

Not sent at all (so kept as maintained in L&P, confirmed by L&P): `roles`, `group_ids`, `managers_emails`,
`delegation`, `company_creditor_account`, and
- `middle_name`: there is none in ProjectForge, sent empty it would clear the middle names in L&P (needed on tickets,
  which must match the passport),
- `abbreviation`: the nickname of ProjectForge is a first name, not the abbreviation of L&P (initials),
- `reference_cost_center`: the Kost1 of an employee isn't among the cost centers sent; whether L&P accepts that is
  unknown, and it would affect every user. Travel managers aren't required by the company settings, so new users
don't need `managers_emails`.

Users: all active employees (`EmployeeService.selectAllActive`) whose user isn't deactivated or deleted; with
`requireStaffNumber` only the ones with a staff number (e.g. no freelancers or temporary staff), with
`requireKost1` only the ones with an active Kost1, with `requireCreditorAccount` new ones (without an entry in
`userEmails`, i.e. never sent before) only with a creditor account; the others are left out (counted as excluded, one
info line per run, no push errors) (and deactivated in L&P, if they exist there). Users without any bookable Kost2 are sent
nevertheless (otherwise they would be deactivated).

Additional users (settings): L&P users who aren't employees, e.g. an external accountant. They are sent with `first_name`, `last_name`, `email` and `accounting_invoice_profile_ids` only (no `ident`,
no cost centers etc.), so everything else is kept as maintained in L&P. Without them, the full replace would
deactivate them, and a missing user with responsibilities lets the whole push fail. An employee with the e-mail
of an additional user is skipped (warning in the log): the additional user keeps the L&P user. The service admin of L&P and guest profiles aren't
additional users: the import doesn't touch them, and e-mails `@lanes-planes.com` are rejected on saving the
settings.

Bookable Kost2 of a user: the active Kost2 (`effectiveKostentraegerStatus` active, not deleted) of all tasks,
- for which one of the user's groups has the right to insert own time sheets (`AccessType.OWN_TIMESHEETS`),
- which are bookable (`TimesheetDao.checkTaskBookable(taskNode, …)`: not closed/deleted, no `TREE_CLOSED`/
  `NO_BOOKING`, `ONLY_LEAFS` respected),
- with the Kost2 of the task (`TaskTree.getKost2List`, including the black/white list of the task),
- restricted to the configured patterns (glob on the formatted number: `*` any characters including dots, `?` a
  single one, the whole number must match, e.g. `5.*.02`). Without patterns, all bookable Kost2 are sent.
- An entry may contain alternatives separated by comma, e.g. `5.*.11, 5.*.12, 5.*.13` for alternative travel time
  types: of the user's Kost2 of the same project (formatted number without the
  Kost2 type) matching the entry, only the ones of the first matching alternative are sent. A user who may book
  only 12 on a project gets 12; general Kost2 aren't affected.

General Kost1 and Kost2: configured lists of formatted numbers sent to every user, independent of the booking
rights (the Kost1 as cost centers, e.g. a range of internal cost centers; the Kost2 as cost units in addition to the bookable
ones). Unknown or inactive ones are skipped with a warning; they are validated on saving the settings. A Kost2 that
is general and bookable is sent once.

Unlike the time sheet access check, membership in the admin group doesn't grant all tasks (otherwise admins would
get every Kost2).

## Safety

- `dryRun=true` by default: the payload is only written to `<work directory>/lanes-and-planes-users.json`, nothing
  is sent (the API key isn't needed). The file contains personal data (names, e-mails).
- No push, if the API key or the invoice profile ids are missing, if fewer than `minUsers` users are found, or if
  the number of users dropped by more than half since the last push (stored in the push state, see below, so it
  survives a restart). To force such a push, set `users` in the push state file to `0`.
- The number of users of the last successful push is stored in the push state
  `<work directory>/lanes-and-planes-state.json`. Without it (very first push, or the file was lost, e.g. by
  moving the work directory) a dropped number of users isn't detected: log event `lanesAndPlanes.stateMissing`
  (warning, not in dry runs). Keep the file with the backups of the work directory. Older files with the e-mails
  of the last push are still read; the e-mails are ignored.
- Only pushed, if the payload changed since the last successful push (in memory; the first run after a restart
  always pushes).
- Errors: log events `lanesAndPlanes.push.failed` / `lanesAndPlanes.push.refused`, tile "Lanes & Planes" on the
  problem dashboard, sync statistics `lanes-and-planes`.

## Configuration

Technical settings in `projectforge.properties` (defaults in
`projectforge-business/src/main/resources/application.properties`, read on start only). The API key stays out of
the database and its history, the dry run switch stays with operations:

```properties
projectforge.lanesandplanes.enabled=true
projectforge.lanesandplanes.apiKey=<API key of L&P>
projectforge.lanesandplanes.dryRun=true
projectforge.lanesandplanes.minUsers=1
projectforge.lanesandplanes.syncIntervalMs=3600000
projectforge.lanesandplanes.initialDelayMs=300000
```

`minUsers` is the only protection against an emptied user list without a push state (see Safety): in production
set it to about 80 % of the expected number of users (employees and additional users), not the default `1`.

Content settings in the configuration parameter `lanesAndPlanes` (JSON, *Administration → Configuration*, edited
by finance/controlling with its own editor, validated on saving, changes traced by the history). Read on every
run, so a change is sent by the next run (hourly by default):

```json
{
  "accountingInvoiceProfileIds": [0],
  "generalKost1": ["1.xxx.xx.xx"],
  "generalKost2": ["5.xxx.xx.xx"],
  "kost2Patterns": ["5.*.02", "5.*.11"],
  "additionalUsers": [{"email": "accountant@example.org", "firstName": "First", "lastName": "Last"}],
  "existingCostObjects": ["50123401 Project - Travel costs"],
  "userEmails": [{"userId": 42, "email": "first.maiden-name@example.org"}],
  "requireStaffNumber": true,
  "requireKost1": true,
  "requireCreditorAccount": true
}
```

- `accountingInvoiceProfileIds`: required, provided by L&P (also needed for the dry run).
- `generalKost1`: sent to all users as cost centers. Empty: `cost_centers` isn't sent.
- `generalKost2`: sent to all users as cost units.
- `kost2Patterns`: restricts the bookable Kost2 per user (cost units). Empty: all. Alternatives separated by comma:
  only the first matching one per project.
- `additionalUsers`: L&P users who aren't employees, see above.
- `existingCostObjects`: the names of the cost centers and cost units already existing in L&P, exactly as there,
  starting with the number without dots (8 digits). In the text mode of the editor the `cost_centers` column of
  the user export can be pasted as it is (split before `, <8 digits>`). The export misses the project Kost2
  (see below): take them from the company-wide list (*Company account → Settings & policies → Manage cost
  centers*), including the deleted ones, if they are still shown there. Take the names of the cost centers from
  the CSV, not copied from the web page: it collapses double spaces of a name.
- `userEmails`: the e-mail of an employee in L&P by user id (user picker in the editor), see below.
- `requireStaffNumber`: only employees with a staff number are sent (default `false`).
- `requireKost1`: only employees with an active Kost1 are sent (default `false`; the Kost1 itself isn't sent).
- `requireCreditorAccount`: new employees are only sent with a creditor account (default `false`). "New" means
  without an entry in `userEmails`, which holds every employee sent before (L&P can't be read): an employee already
  in L&P is sent without one, the creditor account in L&P is kept.

The creditor accounts were filled once from the user export of L&P (`creditor_account` by `personnel_number`,
assigned to the employee with the same staff number, if the account exists in ProjectForge and the employee has
none yet; direct SQL, so no history and a restart afterwards). From then on they are maintained in ProjectForge.

What the persons responsible for L&P do (new and leaving employees, changed e-mails, cost units) is described
in the user guide (`site/_docs/userguide.adoc`, section `lanes_and_planes`), the setup in the admin guide.

### E-mails in L&P

L&P identifies users by their e-mail only, and the ExtAPI can't read users. So the e-mail L&P knows is stored per
user in `userEmails`, and an employee is always sent with it, even if the e-mail in ProjectForge changes later
(e.g. after a marriage): otherwise L&P would deactivate the user and create a new one with the default role.

- Before the first push: compare the `email` column of the L&P user export with ProjectForge and enter only the
  employees whose L&P e-mail differs. All others are sent with their ProjectForge e-mail.
- After every successful push (not in dry runs) ProjectForge adds the employees sent without an entry, with the
  e-mail sent (info in the log, a change in the history of the parameter). Existing entries aren't touched, so
  an entry edited meanwhile isn't overwritten. From then on, a change of the e-mail in ProjectForge doesn't reach
  L&P. If the entries can't be stored, the next run pushes again and retries.
- To change an e-mail in L&P: change it in L&P by hand first, then the entry in `userEmails`.
- Entries of former employees stay (harmless; a returning employee is sent with the known e-mail again).
- The dry run reports the number of employees with an L&P e-mail differing from ProjectForge and the number of
  entries a push would add.

The creditor account is maintained per employee (*HR → Employees*, field *creditor account*, a DATEV account).

## Format of the L&P user export (CSV)

The CSV download of the company account (separator `;`) has the columns `user_id`, `email`, `first_name`,
`middle_name`, `last_name`, `personnel_number`, `abbreviation`, `creditor_account`, `company_creditor_account`,
`reference_cost_center`, `role`, `booking_status`, `travel_managers`, `managed_users`, `cost_centers`,
`invoice_profiles`.

- `booking_status` looks like `active: true, signup_completion: true, invoice_profiles: true, cost_centers: true`.
- `invoice_profiles` (`ID: <id> Name: <name>`) gives the id needed for `accountingInvoiceProfileIds`.
- **There is no column for cost units.** Assigned entries are exported as cost centers, the number without dots
  followed by the name in one string (`<number> <name>`).
- **The export may be incomplete:** entries of the company-wide list that are assigned via "assign all to all
  users" don't necessarily show up per user. Names entered by hand may differ slightly from the generated ones
  (`<number> <project> - <type>`, or `<number> - <project> - <type>`).
- Lists in the CSV are comma separated, but names may contain commas: split before `, <8 digits> `.
- `creditor_account` is the DATEV account of the employee (in ProjectForge `EmployeeDO.konto`); it has to be set
  once per employee, e.g. by comparing the names with the export.
- Role `guest`: guest profiles created by L&P (e-mail `tickets-guest-<number>@lanes-planes.com`). `guest` isn't one
  of the roles of the import documentation.

Consequences:

1. Cost centers are Kost1, cost units are Kost2. ProjectForge sends the general Kost1 as `cost_centers` and the
   general plus the bookable Kost2 as `cost_units`. The full replace of `cost_centers` removes Kost2 entered by
   hand as cost centers from every user; they stay in the company-wide list, unassigned. Deleting them there
   doesn't free their names (L&P checks deleted entries too).
2. Numbers are sent without dots (needed by the DATEV export of L&P), the name of a Kost2 follows the L&P
   convention (`<number> <project> - <type>`). Every Kost that already exists in L&P must be listed with its
   exact L&P name in the existing names of the settings (the `cost_centers` column of the export plus entries of
   the company-wide list missing in the export):
   otherwise its generated name may collide with the existing one and the import of the users fails. Don't use
   "assign all to all users" after the first push: it would undo the restriction until the next push.
3. Guest profiles aren't employees in ProjectForge and aren't sent; the import doesn't touch them.
4. New employees are sent without a travel manager (only needed if the company settings of L&P require it).
5. Personnel numbers and creditor accounts in L&P are overwritten by the ones of
   ProjectForge, if set there. If removed in ProjectForge, they are kept in L&P (see
   [What ProjectForge sends](#what-projectforge-sends)).

## Answers of the L&P support

In short:

1. **Roles:** a role not sent at all is kept (new users get the default role "Reisender"). A role sent empty sets
   the default role "Reisender" for every user. So `roles` isn't sent.
2. **Travel managers:** only required if the company settings of L&P say so; otherwise `managers_emails` needn't be sent.
3. **Guest profiles** aren't created, updated or deactivated by the ExtAPI.
4. **Service admin:** not touched by the import either. It is needed for internal purposes of L&P only and must
   **not** be used as travel manager of the users.
5. **Existing cost centers and cost units** can be reused, if their exact name is sent as `ident` as well. If a
   cost center or cost unit with the same name already exists, the import fails for the users concerned.
   Deactivating or deleting the entries made by hand doesn't prevent that: L&P checks deleted entries as well
   and doesn't allow a duplicate.
6. **Matching by `ident` isn't possible.** A changed e-mail must be changed by hand in L&P before the next import
   runs with the new e-mail.
7. **No test environment.** As long as all existing users are in the payload, none is deactivated. In the worst
   case the import fails and leaves all users untouched.

Consequences in ProjectForge: existing names in the settings (5), the e-mails in L&P stored per user (6), e-mails
`@lanes-planes.com` rejected as additional users (3, 4). 1 and 2 confirm the implementation.

## Open questions

To the L&P support:

- Is the duplicate check of names done across cost centers and cost units together? Kost2 entered by
  hand may be cost centers in L&P, ProjectForge sends Kost2 as cost units: can a cost unit reuse an existing cost
  center by its name, or does it collide?
- Does the DATEV export of L&P work with a reused entry whose `ident` is the whole name (number and text), not
  the number only?
- What happens if the name of a cost center/unit changes for the same `ident` (e.g. a project or Kost2 type is
  renamed in ProjectForge, so the generated name changes)? Is the name of the entry updated, or is a new entry
  created, or does the import of the users fail? And does the old name stay taken (as deleted names do)?

To decide in ProjectForge:

- General Kost1/Kost2 and patterns after reviewing the number of cost centers and cost units per user in the dry
  run.

## Dry run findings

- A dry run against an anonymized database (all users with the same e-mail address) sends a single user: the
  others are skipped as duplicate e-mails. A meaningful comparison with the L&P export needs the real e-mail
  addresses. Skipped users would be deactivated in L&P by a real push, so the warnings in the log matter.
- Without a filter, a user may get a large number of cost units of many Kost2 types: hence the patterns and the
  general list instead of all bookable Kost2.
- The first run starts `initialDelayMs` (default 5 minutes) after the start; for a quick dry run set e.g.
  `initialDelayMs=30000`.

## Before the first real push

1. Make a fresh user export (CSV) in L&P (company account) first: the ExtAPI can't read users, so the export is
   the only source of what L&P knows. For every employee whose L&P e-mail differs from the one in ProjectForge,
   enter the L&P e-mail in `userEmails`; otherwise L&P would deactivate the user and create a new one.
2. Set the invoice profile ids (from the CSV export), the general Kost1 and Kost2 and the patterns in the
   configuration parameter, enter the existing names (the `cost_centers` column of the CSV export and the
   project Kost2 of the company-wide list), set the
   creditor accounts of the employees, and run a dry run.
3. Compare the dry-run file with a fresh CSV export of the L&P users (by e-mail, case-insensitive):
   - active in L&P but missing in ProjectForge → would be deactivated; if one of them has responsibilities, the
     whole push fails,
   - inactive in L&P but sent → would be reactivated,
   - sent but unknown in L&P → new (without travel manager),
   - differing personnel numbers, creditor accounts and names,
   - number of cost centers and cost units per user,
   - every sent cost center/unit whose number exists in L&P must carry the existing name as ident (otherwise the
     import of the users fails).
4. Make sure the L&P account owning the API key is part of the payload, and that every active L&P user with
   responsibilities who isn't an employee (accountants, admins, travel managers) is entered as additional user
   (not the service admin of L&P). Check that no user has the service admin as travel manager (`travel_managers`
   of the export) and change that in L&P by hand.
5. Set `dryRun=false`, restart, check the user import log in the L&P company account (including whether roles,
   managers and cost centers were kept).
