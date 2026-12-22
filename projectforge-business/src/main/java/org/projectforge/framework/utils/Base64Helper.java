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

package org.projectforge.framework.utils;

import org.apache.commons.codec.binary.Base64;

import java.io.*;

/*******************************************************************************************************************************************
 * Helper to encode/decode serializable objects into base64 representation.
 * 
 * @see java.io.ObjectInputStream
 * @see java.io.ObjectOutputStream
 * @author Wolfgang Jung (w.jung@micromata.de)
 * 
 *         TODO DESIGNBUG ueberfluessig
 */
public class Base64Helper
{

  /**
   * Only a byte array may be deserialized: the content comes from the database (compressed user preferences) or from
   * a request, and any other class could be a gadget of a deserialization attack.
   */
  private static final ObjectInputFilter BYTE_ARRAY_ONLY = ObjectInputFilter.Config.createFilter("[B;maxdepth=1;!*");

  /*****************************************************************************************************************************************
   * Convert a given base64 representation of a serialized byte array (see {@link #encodeObject(Object)}) into the
   * byte array. Any other serialized class is refused before it is instantiated.
   *
   * @param base64object a base64 encoded, serialized byte array
   * @return the byte array
   * @throws IOException if the base64 representation doesn't contain a byte array (InvalidClassException for any
   *                     other class)
   * @throws ClassNotFoundException if the deserialized object can not resolved
   */
  public static byte[] decodeByteArray(String base64object) throws IOException, ClassNotFoundException
  {
    try (ObjectInputStream ois = new ObjectInputStream(
        new ByteArrayInputStream(Base64.decodeBase64(base64object.getBytes())))) {
      ois.setObjectInputFilter(BYTE_ARRAY_ONLY);
      Object o = ois.readObject();
      if (!(o instanceof byte[])) {
        throw new InvalidClassException("Not a byte array: " + (o == null ? "null" : o.getClass().getName()));
      }
      return (byte[]) o;
    }
  }

  /*****************************************************************************************************************************************
   * encodes an object into the base64 representation
   * 
   * @param obj a serializable object
   * @return the string representation
   * @throws IOException if the object is not serializable
   */
  public static String encodeObject(Object obj) throws IOException
  {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    ObjectOutputStream oos = new ObjectOutputStream(baos);
    oos.writeObject(obj);
    oos.close();
    return new String(Base64.encodeBase64(baos.toByteArray()));
  }

}
