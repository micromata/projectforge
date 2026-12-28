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

package org.projectforge.business.fibu.kost;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import groovy.lang.Script;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.builder.ReflectionToStringBuilder;
import org.projectforge.business.scripting.GroovyExecutor;
import org.projectforge.business.scripting.ScriptExecutor;
import org.projectforge.common.i18n.Priority;
import org.projectforge.framework.utils.IntRanges;
import org.projectforge.framework.xmlstream.XmlField;
import org.projectforge.framework.xmlstream.XmlObject;
import org.projectforge.framework.xmlstream.XmlOmitField;

import java.io.Serializable;

/**
 * A single row of the business assessment (see {@link BusinessAssessmentConfig}).
 *
 * @author Kai Reinhard
 *
 */
@XmlObject(alias = "row")
@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY, getterVisibility = JsonAutoDetect.Visibility.NONE,
    isGetterVisibility = JsonAutoDetect.Visibility.NONE, setterVisibility = JsonAutoDetect.Visibility.NONE)
@JsonInclude(JsonInclude.Include.NON_DEFAULT)
public class BusinessAssessmentRowConfig implements Serializable
{
  private static final long serialVersionUID = -8441226359103634737L;

  private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BusinessAssessmentRowConfig.class);

  // <row no="1051" id="gesamtleistung" value="umsatzErloese+bestVerdg+aktEigenleistungen" priority="high" title="Gesamtleistung" />

  @XmlOmitField
  @JsonIgnore
  IntRanges accountNumberRanges;

  @XmlField(asAttribute = true)
  private String no;

  @XmlField(asAttribute = true)
  private String id;

  @XmlField(asAttribute = true, alias = "accountRange")
  @JsonProperty("accountRange")
  private String accountRangeConfig;

  @XmlField(alias = "value")
  @JsonProperty("value")
  private String valueConfig;

  private transient Script valueScript;

  @JsonFormat(with = JsonFormat.Feature.ACCEPT_CASE_INSENSITIVE_VALUES) // "high" as in the former config.xml
  private Priority priority;

  @XmlField(asAttribute = true)
  private String title;

  private int indent, scale = -1;

  private String unit;

  @XmlOmitField
  @JsonIgnore
  private boolean initialized;

  public BusinessAssessmentRowConfig()
  {
  }

  /**
   * The number has no other functionality than to be displayed.
   * @return Number to display (e. g. 1051).
   */
  public String getNo()
  {
    return no != null ? no.trim() : null;
  }

  /**
   * The id can be used for referring the row e. g. inside scripts or for calculating values (see {@link #getValue()}).
   * @see #getValue()
   */
  public String getId()
  {
    return id != null ? id.trim() : null;
  }

  /**
   * The amount is calculated by adding all account records of the given account range. The account range is a coma separated list of
   * accounts and account ranges (DATEV accounts) such as "4830,4947", "4000-4799" or "6300,6800-6855".
   * @return the accountRange
   */
  public String getAccountRangeConfig()
  {
    return accountRangeConfig;
  }

  /**
   * The value is optional and used if the amount of this row has to be calculated. If the string starts with '=' then the value is
   * calculated, e. g. "= resultBeforeTaxes + taxesAndOtherIncomes". resultBeforeTaxes and taxesAndOtherIncomes are id's of rows available
   * as variables. <br/>
   * If the string doesn't start with a '=' the value will be taken as Groovy script and the returned value of this script is taken as
   * amount of this row.
   */
  public String getValueConfig()
  {
    return valueConfig;
  }

  /**
   * @return the valueScript
   */
  Script getValueScript()
  {
    if (ScriptExecutor.getDisabled()) {
      // No script runs while scripts are off (the Hub mode): the row has no computed value.
      return null;
    }
    if (valueScript == null && !StringUtils.isBlank(this.valueConfig)) {
      String scr = this.valueConfig.trim();
      if (scr.startsWith("=")) {
        scr = "return " + scr.substring(1);
      }
      this.valueScript = new GroovyExecutor().compileGroovy(scr, false);
    }
    return valueScript;
  }

  /**
   * Priority to display. If a short business assessment is displayed only rows with high priority are shown.
   * @return
   */
  public Priority getPriority()
  {
    return priority;
  }

  /**
   * The title will be displayed.
   */
  public String getTitle()
  {
    return title;
  }

  /**
   * Only for indenting when displaying this row.
   * @return the indent
   */
  public int getIndent()
  {
    return indent;
  }

  /**
   * If not given the standard scale 2 is used.
   * @return the scale
   */
  public int getScale()
  {
    return scale;
  }

  public void setScale(final int scale)
  {
    this.scale = scale;
  }

  /**
   * @return the unit
   */
  public String getUnit()
  {
    return unit;
  }

  /**
   * @return the accountNumberRanges
   */
  public IntRanges getAccountNumberRanges()
  {
    initialize();
    return accountNumberRanges;
  }

  @Override
  public String toString()
  {
    final ReflectionToStringBuilder builder = new ReflectionToStringBuilder(this);
    return builder.toString();
  }

  /**
   * Extract the account ranges of the configured accountRage at set the ranges. Examples: "4830,4947", "4000-4799" or "6300,6800-6855"
   */
  private synchronized void initialize()
  {
    if (initialized) {
      return;
    }
    try {
      accountNumberRanges = new IntRanges(accountRangeConfig);
    } catch (final Exception ex) {
      log.warn("Couldn't parse number range of businessAssessmentRow '" + accountRangeConfig + "':" + ex.getMessage(), ex);
    }
    initialized = true;
  }
}
