/////////////////////////////////////////////////////////////////////////////
//
// Project ProjectForge Community Edition
//         www.projectforge.org
//
// Copyright (C) 2001-2026 Micromata GmbH, Germany (www.micromata.com)
//
// ProjectForge is dual-licensed.
//
// This community edition is free software; you can redistribute it and/or
// modify it under the terms of the GNU General Public License as published
// by the Free Software Foundation; version 3 of the License.
//
// This community edition is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
// Public License for more details.
//
// You should have received a copy of the GNU General Public License along
// with this program; if not, see http://www.gnu.org/licenses/.
//
/////////////////////////////////////////////////////////////////////////////

package org.projectforge.framework.configuration;

import java.util.TimeZone;

/**
 * Configuration parameter class.
 */
public enum ConfigurationParam implements IConfigurationParam
{
  /**
   * System admin email.
   */
  SYSTEM_ADMIN_E_MAIL("systemAdministratorEMail", ConfigurationType.STRING), //
  /**
   * Message of the day, shown on the login page (rich text, see {@link #isRichText()}).
   */
  MESSAGE_OF_THE_DAY("messageOfTheDay", ConfigurationType.TEXT), //

  /**
   * The Calendar domain.
   */
  CALENDAR_DOMAIN("calendarDomain", ConfigurationType.STRING), //
  /**
   * Organization configuration param.
   */
  ORGANIZATION("organization", ConfigurationType.TEXT), //
  /**
   * Default timezone configuration param.
   */
  DEFAULT_TIMEZONE("timezone", ConfigurationType.TIME_ZONE, TimeZone.getDefault().getID()), //
  /**
   * Date formats configuration param.
   */
  DATE_FORMATS("dateFormats", ConfigurationType.STRING, "MM/dd/yyyy;dd/MM/yyyy;dd.MM.yyyy;yyyy-MM-dd"), //
  /**
   * Excel date formats configuration param.
   */
  EXCEL_DATE_FORMATS("excelDateFormats", ConfigurationType.STRING, "MM/DD/YYYY;DD/MM/YYYY;DD.MM.YYYY"), //
  /**
   * Feedback e mail configuration param.
   */
  FEEDBACK_E_MAIL("feedbackEMail", ConfigurationType.STRING), //
  /**
   * Fibu default vat configuration param.
   */
  FIBU_DEFAULT_VAT("fibu.defaultVAT", ConfigurationType.PERCENT), //
  /**
   * Cost configured configuration param.
   */
  COST_CONFIGURED("fibu.costConfigured", ConfigurationType.BOOLEAN), //
  /**
   * The month (1 = January, ..., 12 = December) the fiscal year begins with, on its first day. Default 1: the fiscal
   * year is the calendar year, and nothing in the UI distinguishes the two. Used for the default periods of the
   * finance pages (contribution margin, forecast, reporting, "year to date"), not for vacation or payroll.
   */
  FIBU_FISCAL_YEAR_START_MONTH("fibu.fiscalYearStartMonth", ConfigurationType.LONG, 1), //
  /**
   * The settings of the contribution margin as JSON object (revenue accounts, hourly rate, target percentage,
   * red threshold, kost2 assignments), see {@code ContributionMarginConfig}.
   */
  FIBU_CONTRIBUTION_MARGIN("fibu.contributionMargin", ConfigurationType.JSON), //
  /**
   * The settings of the Lanes &amp; Planes push as JSON object (invoice profile ids, general Kost2, patterns of the
   * user-specific Kost2, target field), see {@code LanesAndPlanesSettings}.
   */
  LANES_AND_PLANES("lanesAndPlanes", ConfigurationType.JSON), //
  /**
   * The settings of the forecast as JSON object (e.g. the hint on the planning date of the forecast statistics),
   * see {@code ForecastConfig}.
   */
  FIBU_FORECAST("fibu.forecast", ConfigurationType.JSON), //
  /**
   * The naming convention of groups as JSON object (description, pattern of the base name, role suffixes), see
   * {@code GroupNomenclatureConfig}. Only a description: the wizards suggest names following it.
   */
  GROUP_NOMENCLATURE("groupNomenclature", ConfigurationType.JSON), //
  /**
   * The account number ranges of debitors and creditors and the schema of the business assessment (BWA) as JSON
   * object, see {@code AccountingConfig}. Formerly configured in config.xml.
   */
  FIBU_ACCOUNTING("fibu.accounting", ConfigurationType.JSON), //
  /**
   * The (re-)definitions of holidays as JSON array (additional holidays, ignored or half working days of the
   * pre-defined ones), see {@code HolidaysConfig}. Formerly configured in config.xml; the default makes Christmas Eve
   * and New Year's Eve half working days.
   */
  HOLIDAYS("holidays", ConfigurationType.JSON,
      "[{\"id\":\"XMAS_EVE\",\"workingDay\":true,\"workFraction\":0.5},"
          + "{\"id\":\"NEW_YEARS_EVE\",\"workingDay\":true,\"workFraction\":0.5}]"), //
  /**
   * The JIRA servers issue keys are linked to as JSON object (default browse url and servers by project), see
   * {@code JiraConfig}. Formerly configured in config.xml.
   */
  JIRA("jira", ConfigurationType.JSON), //
  /**
   * The types of contracts as JSON array of value and label, see {@code ContractType}. Formerly configured in
   * config.xml.
   */
  CONTRACT_TYPES("orga.contractTypes", ConfigurationType.JSON), //
  /**
   * Note on the time sheet edit page regarding the savings by AI (rich text, see {@link #isRichText()}).
   */
  TIMESHEET_NOTE_SAVINGS_BY_AI("timesheet.noteSavingsByAI", ConfigurationType.TEXT), //
  /**
   * Default country phone prefix configuration param.
   */
  DEFAULT_COUNTRY_PHONE_PREFIX("countryPhonePrefix", ConfigurationType.STRING, "+49"), //
  /**
   * Plugin activated configuration param.
   */
  PLUGIN_ACTIVATED("pluginsActivated", ConfigurationType.STRING), //
  /**
   * Hr mailaddress configuration param.
   */
  HR_MAILADDRESS("hr.emailaddress", ConfigurationType.STRING),//
  /**
   * Globally defined, optional tags, the users may add to their time sheets.
   */
  TIMESHEET_TAGS("timesheetTags", ConfigurationType.STRING), //
  /**
   * Groups of cost 2 units whose time sheets must never overlap in time, as if they were one project (e.g. "6" for all
   * cost 2 units 6.*), see org.projectforge.business.timesheet.TimesheetOverlapGroups.
   */
  TIMESHEET_OVERLAP_GROUPS("timesheet.overlapGroups", ConfigurationType.STRING), //
  /**
   * If true, time sheets without cost 2 unit are reported (default false): one saved without (on a task without cost 2
   * units) gets a warning, and the notification rule of these time sheets applies. Booking stays allowed. Applies only if cost units are configured at all, see {@link #isCostDependent()}.
   */
  TIMESHEET_WARN_MISSING_KOST2("timesheet.warnMissingKost2", ConfigurationType.BOOLEAN, false), //
  /**
   * Maximum number of past days (up to yesterday, at most 7) the nightly job books approved vacation as time sheets
   * for, on days without any time sheet; never further back than its last successful run. 0 (default) disables the
   * job. See org.projectforge.business.timesheet.VacationTimesheetAutoBookingJob.
   */
  TIMESHEET_VACATION_AUTO_BOOKING_DAYS("timesheet.vacation.autoBookingDays", ConfigurationType.LONG), //
  /**
   * The task vacation is booked on as time sheets (by the user in the calendar or by the nightly job), see
   * org.projectforge.business.timesheet.TimesheetVacationBookingConfig.
   */
  TIMESHEET_VACATION_TASK_ID("timesheet.vacation.taskId", ConfigurationType.LONG), //
  /**
   * The cost unit (format #.###.##.##) vacation is booked on, together with {@link #TIMESHEET_VACATION_TASK_ID}.
   */
  TIMESHEET_VACATION_KOST2("timesheet.vacation.kost2", ConfigurationType.STRING), //
  /**
   * End date vacation lastr year configuration param.
   */
  END_DATE_VACATION_LAST_YEAR("vacation.lastyear.enddate", ConfigurationType.STRING, "31.03."),
  /**
   * The customer groups and business units as JSON (see
   * org.projectforge.business.fibu.customergroup.CustomerGroupConfig). Maintained on its own page, see
   * {@link #getEditPage()}.
   */
  CUSTOMER_GROUPS("fibu.customerGroups", ConfigurationType.TEXT),
  /**
   * Minimum password length configuration param.
   */
  MIN_PASSWORD_LENGTH("minPasswordLength", ConfigurationType.LONG, 8),
  /**
   * The number of character classes (uppercase letters, lowercase letters, digits, special characters, 0-4) a
   * password must contain. 0: at least one letter and one non-letter only.
   */
  PASSWORD_MIN_CHARACTER_CLASSES("password.minCharacterClasses", ConfigurationType.LONG, 0),
  /**
   * Password Flag Check - configuration, that passwords will be checked that passwords have to change each time a new one is entered.
   */
  PASSWORD_FLAG_CHECK_CHANGE("password.flag.checkChange", ConfigurationType.BOOLEAN, true);

  /**
   * Key.
   */
  private final String key;

  /**
   * Configuration Type.
   */
  private final ConfigurationType type;

  /**
   * Default string value.
   */
  private final String defaultStringValue;

  /**
   * Default int value.
   */
  private final int defaultIntValue;

  /**
   * Default boolean value.
   */
  private final boolean defaultBooleanValue;

  /**
   * Key will be used e. g. for i18n.
   *
   * @return
   */
  @Override
  public String getKey()
  {
    return key;
  }

  @Override
  public ConfigurationType getType()
  {
    return type;
  }

  /**
   * @return The full i18n key including the i18n prefix "administration.configuration.param.".
   */
  @Override
  public String getI18nKey()
  {
    return "administration.configuration.param." + key;
  }

  @Override
  public String getDefaultStringValue()
  {
    return defaultStringValue;
  }

  @Override
  public long getDefaultLongValue()
  {
    return defaultIntValue;
  }

  @Override
  public boolean getDefaultBooleanValue()
  {
    return defaultBooleanValue;
  }

  /**
   * @return The full i18n key including the i18n prefix "administration.configuration.param." and the suffix
   * ".description".
   */
  @Override
  public String getDescriptionI18nKey()
  {
    return "administration.configuration.param." + key + ".description";
  }

  /**
   * @return Who may change this parameter. The finance parameters are maintained by PF_Finance and
   * PF_Controlling only, the controlling parameters by members of both groups only, all others by PF_Admin only (see
   * ConfigurationDao.hasAccess).
   */
  public ConfigurationEditors getEditors()
  {
    switch (this) {
      case FIBU_DEFAULT_VAT:
      case FIBU_FISCAL_YEAR_START_MONTH:
      case END_DATE_VACATION_LAST_YEAR:
      case TIMESHEET_NOTE_SAVINGS_BY_AI:
      case TIMESHEET_TAGS:
      case TIMESHEET_VACATION_AUTO_BOOKING_DAYS:
      case TIMESHEET_VACATION_TASK_ID:
      case TIMESHEET_VACATION_KOST2:
      case TIMESHEET_WARN_MISSING_KOST2:
      case CUSTOMER_GROUPS:
      case LANES_AND_PLANES:
      case FIBU_FORECAST:
      case FIBU_ACCOUNTING:
      case GROUP_NOMENCLATURE:
        return ConfigurationEditors.FINANCE;
      case TIMESHEET_OVERLAP_GROUPS:
        return ConfigurationEditors.CONTROLLING;
      default:
        return ConfigurationEditors.ADMIN;
    }
  }

  /**
   * @return The category the configuration list groups the parameter by. Every parameter needs one (no default
   * branch, so a new parameter without a category throws).
   */
  public ConfigurationCategory getCategory()
  {
    switch (this) {
      case SYSTEM_ADMIN_E_MAIL:
      case FEEDBACK_E_MAIL:
      case MESSAGE_OF_THE_DAY:
      case CALENDAR_DOMAIN:
      case PLUGIN_ACTIVATED:
      case JIRA:
        return ConfigurationCategory.SYSTEM;
      case MIN_PASSWORD_LENGTH:
      case PASSWORD_MIN_CHARACTER_CLASSES:
      case PASSWORD_FLAG_CHECK_CHANGE:
        return ConfigurationCategory.SECURITY;
      case ORGANIZATION:
      case DEFAULT_TIMEZONE:
      case DATE_FORMATS:
      case EXCEL_DATE_FORMATS:
      case DEFAULT_COUNTRY_PHONE_PREFIX:
      case HOLIDAYS:
        return ConfigurationCategory.REGIONAL;
      case FIBU_DEFAULT_VAT:
      case FIBU_FISCAL_YEAR_START_MONTH:
      case COST_CONFIGURED:
      case FIBU_CONTRIBUTION_MARGIN:
      case FIBU_FORECAST:
      case FIBU_ACCOUNTING:
      case CUSTOMER_GROUPS:
      case LANES_AND_PLANES:
      case GROUP_NOMENCLATURE:
        return ConfigurationCategory.FINANCE;
      case TIMESHEET_TAGS:
      case TIMESHEET_OVERLAP_GROUPS:
      case TIMESHEET_WARN_MISSING_KOST2:
      case TIMESHEET_NOTE_SAVINGS_BY_AI:
      case TIMESHEET_VACATION_AUTO_BOOKING_DAYS:
      case TIMESHEET_VACATION_TASK_ID:
      case TIMESHEET_VACATION_KOST2:
        return ConfigurationCategory.TIMESHEET;
      case HR_MAILADDRESS:
      case END_DATE_VACATION_LAST_YEAR:
      case CONTRACT_TYPES:
        return ConfigurationCategory.HR;
    }
    throw new IllegalStateException("No category given for configuration parameter " + this);
  }

  /**
   * @return The key of the property (projectforge.properties) this parameter was configured by before, or null. Its
   * value is taken over once, when the parameter's row is created (see ConfigurationDao), afterwards only the
   * parameter applies (also if cleared there).
   */
  public String getLegacyProperty()
  {
    switch (this) {
      case TIMESHEET_VACATION_TASK_ID:
        return "projectforge.timesheet.vacation.taskId";
      case TIMESHEET_VACATION_KOST2:
        return "projectforge.timesheet.vacation.kost2";
      default:
        return null;
    }
  }

  /**
   * @return The route (relative to the next app) of the page this parameter is maintained on, or null if it
   * is edited on the configuration page itself. A parameter with its own page is read-only on the
   * configuration page: its value has a structure only that page validates.
   */
  public String getEditPage()
  {
    return this == CUSTOMER_GROUPS ? "customerGroups" : null;
  }

  /**
   * @return True for a parameter that only applies if cost units are configured ({@link #COST_CONFIGURED}): the
   * configuration list doesn't show it otherwise.
   */
  public boolean isCostDependent()
  {
    return this == TIMESHEET_WARN_MISSING_KOST2;
  }

  /**
   * @return True for a TEXT parameter edited and stored as rich text (the HTML of the next app's rich text editor),
   * rendered sanitized where it is shown.
   */
  public boolean isRichText()
  {
    return this == TIMESHEET_NOTE_SAVINGS_BY_AI || this == MESSAGE_OF_THE_DAY;
  }

  /**
   * @return The parameter of the given key, or null if unknown.
   */
  public static ConfigurationParam ofKey(final String key)
  {
    for (final ConfigurationParam param : values()) {
      if (param.key.equals(key)) {
        return param;
      }
    }
    return null;
  }

  /**
   * Instantiates a new Configuration param.
   *
   * @param key    the key
   * @param type   the type
   */
  ConfigurationParam(final String key, final ConfigurationType type)
  {
    this(key, type, null);
  }

  /**
   * Instantiates a new Configuration param.
   *
   * @param key                the key
   * @param type               the type
   * @param defaultStringValue the default string value
   */
  ConfigurationParam(final String key, final ConfigurationType type, final String defaultStringValue)
  {
    this(key, type, defaultStringValue, 0, false);

  }

  /**
   * Instantiates a new Configuration param.
   *
   * @param key             the key
   * @param type            the type
   * @param defaultIntValue the default int value
   */
  ConfigurationParam(final String key, final ConfigurationType type, final int defaultIntValue)
  {
    this(key, type, null, defaultIntValue, false);
  }

  /**
   * Instantiates a new Configuration param.
   *
   * @param key                 the key
   * @param type                the type
   * @param defaultBooleanValue the default boolean value
   */
  ConfigurationParam(final String key, final ConfigurationType type, final boolean defaultBooleanValue)
  {
    this(key, type, null, 0, defaultBooleanValue);
  }

  /**
   * Instantiates a new Configuration param.
   *
   * @param key                 the key
   * @param type                the type
   * @param defaultStringValue  the default string value
   * @param defaultIntValue     the default int value
   * @param defaultBooleanValue the default boolean value
   */
  ConfigurationParam(final String key, final ConfigurationType type, final String defaultStringValue, final int defaultIntValue,
      final boolean defaultBooleanValue)

  {
    this.key = key;
    this.type = type;
    this.defaultStringValue = defaultStringValue;
    this.defaultIntValue = defaultIntValue;
    this.defaultBooleanValue = defaultBooleanValue;
  }
}
