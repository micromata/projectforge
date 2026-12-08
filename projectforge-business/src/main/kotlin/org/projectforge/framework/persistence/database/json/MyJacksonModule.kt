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

package org.projectforge.framework.persistence.database.json

import tools.jackson.databind.*
import tools.jackson.databind.deser.ValueDeserializerModifier
import tools.jackson.databind.module.SimpleModule
import tools.jackson.databind.ser.ValueSerializerModifier
import org.projectforge.framework.persistence.entities.AbstractBaseDO

/**
 * WIP: Trying to export and import whole database as json (for db migration and for creating test data).
 *
 * @author Kai Reinhard
 */
class MyJacksonModule: SimpleModule() {
    private val objectIdRegistry = ObjectIdRegistry()

    override fun setupModule(context: SetupContext) {
        super.setupModule(context)
        context.addSerializerModifier(object : ValueSerializerModifier() {
            override fun modifySerializer(
                    config: SerializationConfig, desc: BeanDescription.Supplier, serializer: ValueSerializer<*>): ValueSerializer<*> {
                return if (AbstractBaseDO::class.java.isAssignableFrom(desc.getBeanClass())) {
                    @Suppress("UNCHECKED_CAST")
                    AbstractBaseDOSerializer(serializer as ValueSerializer<Any>, objectIdRegistry)
                } else serializer
            }
        })
        context.addDeserializerModifier(object : ValueDeserializerModifier() {
            override fun modifyDeserializer(config: DeserializationConfig, beanDesc: BeanDescription.Supplier, deserializer: ValueDeserializer<*>): ValueDeserializer<*> {
                return super.modifyDeserializer(config, beanDesc, deserializer)
            }
        })
    }
}
