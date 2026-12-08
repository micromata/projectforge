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

import com.fasterxml.jackson.annotation.JsonInclude
import tools.jackson.core.JsonEncoding
import tools.jackson.core.JsonGenerator
import tools.jackson.databind.SerializationFeature
import tools.jackson.databind.json.JsonMapper
import jakarta.persistence.EntityManagerFactory
import org.hibernate.Session
import org.projectforge.ProjectForgeVersion
import org.projectforge.common.json.PfJsonMapper
import org.projectforge.common.json.fieldsOnly
import org.projectforge.common.json.inclusion
import org.projectforge.framework.ToStringUtil
import org.projectforge.framework.json.TimestampSerializer
import org.projectforge.framework.json.UtilDateFormat
import org.projectforge.framework.json.UtilDateSerializer
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.time.PFDateTime
import org.slf4j.LoggerFactory
import java.io.InputStream
import java.io.OutputStream
import java.io.Writer
import java.sql.Timestamp

/**
 * WIP: Trying to export and import whole database as json (for db migration and for creating test data).
 *
 * @author Kai Reinhard
 */
class DatabaseWriter(val emgrFactory: EntityManagerFactory) {
    private val log = LoggerFactory.getLogger(DatabaseWriter::class.java)

    private lateinit var writer: Writer

    /**
     * @param out
     */
    fun dump(out: OutputStream?) {
        val jgen = getObjectMapper().createGenerator(out, JsonEncoding.UTF8)
        jgen.writeStartObject();
        jgen.writeStringProperty("date", PFDateTime.now().isoString)
        jgen.writeStringProperty("app", ProjectForgeVersion.APP_ID)
        jgen.writeStringProperty("version", ProjectForgeVersion.VERSION_STRING)
        jgen.writeStringProperty("user", ThreadLocalUserContext.loggedInUser!!.username)
        jgen.writeArrayPropertyStart("database")
       /* val session = sessionFactory.openSession()
        session.use {
            dump(PFUserDO::class.java, session, jgen)
            val entities = emgrFactory.metadataRepository.tableEntities
            for (entity in entities) {
                val entityClass = entity.javaType
                //val entitySimpleName = entityClass.simpleName
                //val entityType = entityClass.name
                log.info("entityClass: ${entityClass.name}")
            }
        }*/
        jgen.writeEndArray()
        jgen.writeEndObject()
        jgen.flush()
    }

    @Suppress("UNUSED_PARAMETER")
    fun restore(inputStream: InputStream) {
        //createObjectMapper().readValue(in, )
    }

    private fun getObjectMapper(): JsonMapper = objectMapper

    private fun dump(entityClass: Class<*>, session: Session, jgen: JsonGenerator) {
        val sql = "select o from ${entityClass.name} o"
        val list = session.createQuery(sql, Any::class.java).setReadOnly(true).list()
        if (list.isEmpty()) return
        jgen.writeStartObject();
        jgen.writeArrayPropertyStart("${entityClass.simpleName}")
        list.forEach {
            var obj = it!!
            //var type = it::class.java
            jgen.writePOJO(obj)
        }
        jgen.writeEndArray()
        jgen.writeEndObject()
    }

    companion object {
        private val objectMapper: JsonMapper by lazy { createObjectMapper() }

        private fun createObjectMapper(): JsonMapper {
            val module = MyJacksonModule()
            module.addSerializer(java.util.Date::class.java, UtilDateSerializer(UtilDateFormat.ISO_DATE_TIME_SECONDS))
            module.addSerializer(Timestamp::class.java, TimestampSerializer(UtilDateFormat.ISO_DATE_TIME_MILLIS))
            module.addSerializer(java.sql.Date::class.java, ToStringUtil.SqlDateSerializer())
            val mapper = PfJsonMapper.builder()
                .fieldsOnly()
                .inclusion(JsonInclude.Include.NON_DEFAULT) // Jackson 2: NON_NULL, then NON_DEFAULT (the last one wins).
                .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
                .disable(SerializationFeature.FAIL_ON_SELF_REFERENCES)
                .addModule(module)
                .addModule(PfJsonMapper.kotlinModule())
                .build()
            return mapper
        }
    }
}
