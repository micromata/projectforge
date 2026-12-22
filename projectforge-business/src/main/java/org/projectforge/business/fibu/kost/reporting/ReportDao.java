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

package org.projectforge.business.fibu.kost.reporting;

import com.thoughtworks.xstream.XStream;
import org.projectforge.business.PfCaches;
import org.projectforge.business.fibu.kost.BuchungssatzDO;
import org.projectforge.business.fibu.kost.BuchungssatzDao;
import org.projectforge.business.fibu.kost.BuchungssatzFilter;
import org.projectforge.business.fibu.kost.reallocation.BuchungssatzKost2ShareService;
import org.projectforge.business.user.ProjectForgeGroup;
import org.projectforge.framework.access.AccessChecker;
import org.projectforge.framework.xmlstream.XStreamHelper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.List;

/**
 * @author Kai Reinhard
 */
@Service
public class ReportDao {
  private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ReportDao.class);

  private XStream xstream;

  @Autowired
  private AccessChecker accessChecker;

  @Autowired
  private BuchungssatzDao buchungssatzDao;

  @Autowired
  private BuchungssatzKost2ShareService buchungssatzKost2ShareService;

  public ReportDao() {
    xstream = XStreamHelper.createStrictXStream(ReportObjective.class);
  }

  /**
   * Erzeugt einen Report ohne Zeitraumangabe. Es wird lediglich das ReportObjective als xml vom InputStream
   * deserialisiert und dem erzeugtem Report zugewiesen.
   *
   * @param reportObjectiveAsXml ReportObjective als XML.
   * @see #deserializeFromXML(InputStream)
   */
  public Report createReport(InputStream reportObjectiveAsXml) {
    accessChecker.checkIsLoggedInUserMemberOfGroup(ProjectForgeGroup.FINANCE_GROUP,
        ProjectForgeGroup.CONTROLLING_GROUP);
    ReportObjective reportObjective = deserializeFromXML(reportObjectiveAsXml);

    if (reportObjective == null) {
      return null;
    }

    Report report = new Report(reportObjective);
    return report;
  }

  /**
   * Only for test cases.
   *
   * @param reportObjectiveAsXml
   * @return
   */
  public Report createReport(String reportObjectiveAsXml) {
    accessChecker.checkIsLoggedInUserMemberOfGroup(ProjectForgeGroup.FINANCE_GROUP,
        ProjectForgeGroup.CONTROLLING_GROUP);
    ReportObjective reportObjective = deserializeFromXML(reportObjectiveAsXml);
    Report report = new Report(reportObjective);
    return report;
  }

  /**
   * Zeitraum muss gegeben sein. Liest die Buchungssätze anhand des Zeitraums aus der Datenbank und selektiert anhand
   * des ReportObjectives die zu verwendenden Buchungssätze.
   *
   * @param report
   * @see Report#select(List)
   */
  public void loadReport(Report report) {
    accessChecker.checkIsLoggedInUserMemberOfGroup(ProjectForgeGroup.FINANCE_GROUP,
        ProjectForgeGroup.CONTROLLING_GROUP);
    final BuchungssatzFilter filter = new BuchungssatzFilter();
    filter.setFromYear(report.getFromYear());
    filter.setFromMonth(report.getFromMonth());
    filter.setToYear(report.getToYear());
    filter.setToMonth(report.getToMonth());
    final List<BuchungssatzDO> list = buchungssatzDao.select(filter);
    // The selection formats kost1 and kost2 of every record (and the BWA reads the accounts): replace the lazy
    // proxies by the cached instances, otherwise each distinct cost unit and account is fetched by its own query.
    // This also keeps the records usable after the request, as the report lives in the user's session.
    final PfCaches pfCaches = PfCaches.getInstance();
    list.forEach(pfCaches::initialize);
    // Reallocated records count with their kost2 shares (effective view), so the kost2 filters of the report objectives
    // see the reallocated kost2.
    report.select(buchungssatzKost2ShareService.expand(list));
  }

  public ReportObjective deserializeFromXML(String xml) {
    try {
      ReportObjective reportObjective = (ReportObjective) xstream.fromXML(xml);
      return reportObjective;
    } catch (Throwable ex) {
      log.error("Can't deserialize report: " + ex.getMessage(), ex);
      return null;
    }
  }

  public ReportObjective deserializeFromXML(InputStream is) {
    try {
      ReportObjective reportObjective = (ReportObjective) xstream.fromXML(is);
      return reportObjective;
    } catch (Throwable ex) {
      log.error("Can't deserialize report: " + ex.getMessage(), ex);
      return null;
    }
  }

  public String serializeToXML(ReportObjective report) {
    String xml = xstream.toXML(report);
    return xml;
  }

}
