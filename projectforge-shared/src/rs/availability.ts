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

// The availability of persons (VacationExportRest, GET /rs/vacationExport/users, /groups and /userView): their vacations
// and availability entries of the next weeks, as the quick view of next shows them; the favorites are those of the team
// vacation calendar (/initial, /favorites/*). See src/rs/app-auth.ts for @server.

/** A person or group the user may pick (own groups, everybody for HR and finance staff). @server org.projectforge.rest.dto.VacationExportRef */
export interface VacationExportRef {
  id: number;
  displayName?: string | null;
}

/** A day of the period shown. @server org.projectforge.rest.dto.VacationChartDay */
export interface VacationChartDay {
  /** `yyyy-MM-dd`. */
  date: string;
  workingDay: boolean;
  /** The name of the holiday, in the language of the user. */
  holiday?: string | null;
}

/** A vacation, approved or in progress, cut to the period. @server org.projectforge.rest.dto.VacationExportVacation */
export interface VacationExportVacation {
  startDate?: string | null;
  endDate?: string | null;
  halfDayBegin: boolean;
  halfDayEnd: boolean;
  /** `APPROVED`, `IN_PROGRESS` or `REJECTED` (not shown by the app). */
  status?: string | null;
}

/**
 * An availability entry, cut to the period: [label] its type (only for the person and HR staff, else a neutral title),
 * [comment] the public one, [absent] not available (away as on vacation).
 * @server org.projectforge.rest.dto.VacationExportAvailability
 */
export interface VacationExportAvailability {
  startDate?: string | null;
  endDate?: string | null;
  label: string;
  comment?: string | null;
  absent?: boolean;
  /** `NOT_AVAILABLE`, `REMOTE_REACHABLE`, `REACHABLE_IF_NEEDED`. */
  status?: string | null;
}

/** The absences of a person. @server org.projectforge.rest.dto.VacationExportRow */
export interface VacationExportRow {
  user: VacationExportRef;
  vacations: VacationExportVacation[];
  availabilities?: VacationExportAvailability[];
}

/** The period from Monday of this week on, a row per person in the order asked for. @server org.projectforge.rest.dto.VacationExportView */
export interface VacationExportView {
  days: VacationChartDay[];
  rows: VacationExportRow[];
}

/** A favorite of the team vacation calendar: a choice of persons and groups. @server org.projectforge.rest.dto.VacationExportFavoriteInfo */
export interface VacationExportFavoriteInfo {
  id: number;
  name: string;
  userIds: number[];
  groupIds: number[];
}

/** The part of the team calendar's start the app reads: its favorites. @server org.projectforge.rest.dto.VacationExportInitial */
export interface VacationExportInitial {
  favorites: VacationExportFavoriteInfo[];
}

/** The persons and groups of a favorite, only those the user may still pick. @server org.projectforge.rest.dto.VacationExportSelection */
export interface VacationExportSelection {
  users: VacationExportRef[];
  groups: VacationExportRef[];
}

/** The choice saved as a favorite (only these fields of the team calendar's request). @request org.projectforge.rest.dto.VacationExportRequest */
export interface VacationExportChoice {
  userIds: number[];
  groupIds: number[];
}
