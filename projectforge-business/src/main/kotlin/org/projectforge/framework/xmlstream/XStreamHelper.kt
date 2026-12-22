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

package org.projectforge.framework.xmlstream

import com.thoughtworks.xstream.XStream
import com.thoughtworks.xstream.security.NoTypePermission
import com.thoughtworks.xstream.security.NullPermission
import com.thoughtworks.xstream.security.PrimitiveTypePermission

/**
 * Some helpers for using XStream (with proper UTF-8 encoding).
 *
 * @author Kai Reinhard
 */
object XStreamHelper {
  /**
   * All classes of ProjectForge and its plugins, in all sub packages (an XStream wildcard `*` matches only one
   * package level, `**` all of them).
   */
  const val PROJECTFORGE_TYPES_WILDCARD = "org.projectforge.**"

  /**
   * Creates an XStream that deserializes only the types of the XStream default allowlist (null, primitives, arrays,
   * String, numbers, dates, java.time, collections, maps, enums, ...) and the given types. Never allow any type
   * (`AnyTypePermission.ANY`) or whole JDK packages such as `java.lang.*` (e.g. `java.lang.ProcessBuilder`): a type
   * given in the xml would be instantiated, a gadget chain on the classpath could run code.
   *
   * @param types: types will be declared as [XStream.allowTypes] and used for processing annotations as well via
   * [XStream.processAnnotations].
   * @return new XStream initialized with UTF-8 DomDriver.
   */
  @JvmStatic
  fun createXStream(vararg types: Class<*>): XStream {
    val xstream = XStream()
    xstream.allowTypes(types)
    xstream.processAnnotations(types)
    return xstream
  }

  /**
   * As [createXStream], but without the XStream default allowlist: only null, primitives, String, ArrayList (the lists
   * of the given types) and the given types. For xml from users (e.g. uploaded report objectives): the default allowlist
   * still contains types such as all collections and URL (a HashSet of URLs resolves their hosts while unmarshalling).
   */
  @JvmStatic
  fun createStrictXStream(vararg types: Class<*>): XStream {
    val xstream = XStream()
    xstream.addPermission(NoTypePermission.NONE)
    xstream.addPermission(NullPermission.NULL)
    xstream.addPermission(PrimitiveTypePermission.PRIMITIVES)
    xstream.allowTypes(arrayOf(String::class.java, java.util.ArrayList::class.java))
    xstream.allowTypes(types)
    xstream.processAnnotations(types)
    return xstream
  }

  @JvmStatic
  fun toXml(xstream: XStream, obj: Any?): String {
    return xstream.toXML(obj)
  }

  @JvmStatic
  fun fromXml(xstream: XStream, xml: String?): Any? {
    xml ?: return null
    return xstream.fromXML(xml)
  }

  @JvmStatic
  fun fromXml(xstream: XStream, xml: String?, packageNameOld: String?, packageNameNew: String?): Any? {
    xstream.aliasPackage(packageNameOld, packageNameNew)
    return fromXml(xstream, xml)
  }
}
