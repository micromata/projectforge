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

package org.projectforge.rest.config

import com.fasterxml.jackson.annotation.JsonInclude
import tools.jackson.core.JsonParser
import tools.jackson.databind.*
import tools.jackson.databind.deser.ValueDeserializerModifier
import tools.jackson.databind.deser.DeserializationProblemHandler
import tools.jackson.databind.module.SimpleModule
import tools.jackson.databind.json.JsonMapper
import io.github.oshai.kotlinlogging.KotlinLogging
import org.hibernate.proxy.AbstractLazyInitializer
import org.projectforge.business.address.AddressbookDO
import org.projectforge.business.calendar.StyledTeamCalendar
import org.projectforge.business.calendar.event.model.ICalendarEvent
import org.projectforge.business.fibu.EmployeeDO
import org.projectforge.business.fibu.KundeDO
import org.projectforge.business.fibu.kost.Kost1DO
import org.projectforge.business.fibu.kost.Kost2DO
import org.projectforge.business.task.TaskDO
import org.projectforge.business.teamcal.admin.model.TeamCalDO
import org.projectforge.business.timesheet.TimesheetDO
import org.projectforge.common.BeanHelper
import org.projectforge.common.json.PfJsonMapper
import org.projectforge.common.json.fieldsOnly
import org.projectforge.common.json.inclusion
import org.projectforge.framework.files.Attachment
import org.projectforge.framework.json.HibernateProxySerializer
import org.projectforge.framework.json.JsonUtils
import org.projectforge.framework.persistence.user.entities.GroupDO
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.rest.calendar.*
import org.projectforge.rest.config.JacksonConfiguration.Companion.registerAllowedUnknownProperties
import org.projectforge.rest.dto.*
import org.projectforge.rest.json.*
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.math.BigDecimal
import java.time.ZoneOffset
import java.util.Date
import java.util.TimeZone

private val log = KotlinLogging.logger {}

/**
 * Base configuration of all Spring rest calls. Unknown properties not avoidable by the client might be registered through
 * [registerAllowedUnknownProperties]. For example PFUserDO.fullname is provided as service for the clients, but is
 * an unknown field by PFUserDO.
 */
@Configuration
open class JacksonConfiguration {
  companion object {
    private val allowedUnknownProperties = mutableMapOf<Class<*>, MutableSet<String>>()

    private val allowedUnknownGlobalProperties = mutableSetOf<String>()

    private val globalPropertiesBlackList = mutableMapOf<Class<*>, MutableSet<String>>()

    private val registeredSerializers = mutableListOf<MySerializer<*>>()

    private val registeredDeserializers = mutableListOf<MyDeserializer<*>>()

    private val registeredDelegatingDeserializers = mutableListOf<Class<*>>()

    private class MySerializer<T>(val cls: Class<out T>, val serializer: ValueSerializer<T>)
    private class MyDeserializer<T : Any>(val cls: Class<T>, val deserializer: ValueDeserializer<T>)

    /**
     * Plugins may register your own serializers on startup.
     */
    @JvmStatic
    fun <T> register(cls: Class<out T>, serializer: ValueSerializer<T>) {
      registeredSerializers.add(MySerializer(cls, serializer))
      throw IllegalArgumentException("Not yet implemented (type hassle see below).")
    }

    /**
     * Plugins may register your own deserializers on startup.
     */
    @JvmStatic
    fun <T : Any> register(cls: Class<T>, deserializer: ValueDeserializer<T>) {
      registeredDeserializers.add(MyDeserializer(cls, deserializer))
      throw IllegalArgumentException("Not yet implemented (type hassle see below).")
    }

    /**
     * Plugins may register your own deserializers on startup.
     * @see [IdObjectDeserializer.create] for restriction of supported bean classes.
     */
    @JvmStatic
    fun registeredDelegatingDeserializer(vararg classes: Class<*>) {
      classes.forEach { cls ->
        registeredDelegatingDeserializers.add(cls)
      }
    }

    /**
     * Properties (field) sent by any client and unknown by the server will result in an exception and BAD_REQUEST.
     * In special cases you may add properties, which should be simply ignored.
     */
    @JvmStatic
    fun registerAllowedUnknownProperties(clazz: Class<*>, vararg properties: String) {
      synchronized(allowedUnknownProperties) {
        val set = allowedUnknownProperties[clazz]
        if (set == null) {
          allowedUnknownProperties[clazz] = mutableSetOf(*properties)
        } else {
          set.addAll(properties)
        }
      }
    }

    /**
     * Properties (field) sent by any client and unknown by the server will result in an exception and BAD_REQUEST.
     * In special cases you may add properties, which should be simply ignored.
     */
    @JvmStatic
    fun registerAllowedUnknownGlobalProperties(vararg properties: String) {
      synchronized(allowedUnknownGlobalProperties) {
        allowedUnknownGlobalProperties.addAll(properties)
      }
    }

    init {
      registerAllowedUnknownGlobalProperties("displayName", "attachmentsSizeFormatted")
      registerAllowedUnknownProperties(
        Attachment::class.java,
        "sizeHumanReadable",
        "createdFormatted",
        "lastUpdateFormatted",
        "lastUpdateTimeAgo",
        "encrypted",
      )
      registerAllowedUnknownProperties(
        ServerData::class.java,
        "id"
      ) // Sometimes send by client, don't know, why. Not needed.
      registerAllowedUnknownProperties(PFUserDO::class.java, "fullname")
      registerAllowedUnknownProperties(KundeDO::class.java, "id")
      // reminderDuration* will be there after function switchToTimesheet is used:
      registerAllowedUnknownProperties(TimesheetDO::class.java, "reminderDuration", "reminderDurationUnit")
      registerAllowedUnknownProperties(
        Kost2DO::class.java,
        "nummernkreis",
        "teilbereich",
        "bereich",
        "endziffer",
        "formattedNumber"
      )
      registerAllowedUnknownProperties(TeamEvent::class.java, "task") // Switch from time sheet.
      registerAllowedUnknownProperties(StyledTeamCalendar::class.java, "label", "filterType")

      registeredDelegatingDeserializer(
        Employee::class.java,
        User::class.java,
        Group::class.java,
        Customer::class.java,
        Konto::class.java,
        Kost1::class.java,
        Kost2::class.java,
        Project::class.java
      )
    }
  }

  @Value("\${projectforge.rest.json.failOnUnknownJsonProperties:false}")
  private var failOnUnknownJsonProperties: Boolean = false

  private var objectMapper: JsonMapper? = null

  /**
   * The mapper of the REST api (Spring MVC's `JacksonJsonHttpMessageConverter` takes this bean instead of the one of
   * Spring Boot's auto-configuration). Starts from [PfJsonMapper.builder], i.e. with the defaults of Jackson 2.
   */
  @Bean
  open fun objectMapper(): JsonMapper {
    objectMapper?.let { return it }
    if (failOnUnknownJsonProperties) {
      log.warn { "Unknown JSON properties are not allowed in REST call, due to configuration in projectforge.properties:projectforge.rest.json.failOnUnknownJsonProperties (OK, but Rest calls may fail)." }
    }
    val module = object : SimpleModule() {
      override fun setupModule(context: SetupContext) {
        super.setupModule(context)
        context.addHandler(object : DeserializationProblemHandler() {
          override fun handleUnknownProperty(
            ctxt: DeserializationContext,
            p: JsonParser,
            deserializer: ValueDeserializer<*>,
            beanOrClass: Any?,
            propertyName: String
          ): Boolean {
            if (beanOrClass == null)
              return false
            val clazz = if (beanOrClass is Class<*>) beanOrClass else beanOrClass.javaClass
            val ignore = if (allowedUnknownGlobalProperties.contains(propertyName)) {
              // Don't ignore global properties if setter is available.
              BeanHelper.determineSetter(clazz, propertyName) == null
            } else {
              allowedUnknownProperties[clazz]?.contains(propertyName) ?: false
            }
            if (ignore) {
              // A handled property is not skipped by Jackson: an object or array value would be read as properties.
              p.skipChildren()
            }
            return ignore
          }
        })
      }
    }
    module.setDeserializerModifier(object : ValueDeserializerModifier() {
      override fun modifyDeserializer(
        config: DeserializationConfig,
        beanDesc: BeanDescription.Supplier,
        deserializer: ValueDeserializer<*>
      ): ValueDeserializer<*> {
        registeredDelegatingDeserializers.forEach {
          if (beanDesc.beanClass == it) {
            return IdObjectDeserializer(deserializer, it)
          }
        }
        return deserializer
      }
    })
    JsonUtils.initializeMapper(module)
    module.addDeserializer(String::class.java, TextDeserializer())
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") // Typed like the deserializers (see Deserializers.kt).
    module.addDeserializer(java.lang.Integer::class.java, IntDeserializer())
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    module.addDeserializer(java.lang.Long::class.java, LongDeserializer())
    module.addDeserializer(BigDecimal::class.java, BigDecimalDeserializer())
    module.addDeserializer(Date::class.java, UtcDateDeserializer())

    module.addSerializer(Kost1DO::class.java, Kost1DOSerializer())
    module.addSerializer(Kost2DO::class.java, Kost2DOSerializer())
    module.addSerializer(KundeDO::class.java, KundeDOSerializer())

    module.addSerializer(PFUserDO::class.java, PFUserDOSerializer())
    module.addDeserializer(PFUserDO::class.java, PFUserDODeserializer())

    module.addSerializer(GroupDO::class.java, GroupDOSerializer())
    module.addSerializer(TaskDO::class.java, TaskDOSerializer())
    module.addSerializer(AddressbookDO::class.java, AddressbookDOSerializer())
    module.addSerializer(EmployeeDO::class.java, EmployeeDOSerializer())

    // Calendar serializers
    module.addSerializer(TeamCalDO::class.java, TeamCalDOSerializer())
    module.addDeserializer(ICalendarEvent::class.java, ICalendarEventDeserializer())

    module.addSerializer(FullCalendarEvent.EventDate::class.java, EventDateSerializer())
    module.addDeserializer(FullCalendarEvent.EventDate::class.java, EventDateDeserializer())

    module.addSerializer(AbstractLazyInitializer::class.java, HibernateProxySerializer())

    registeredSerializers.forEach {
      //module.addSerializer(it.cls, it.serializer) // Type hassle
    }
    registeredDeserializers.forEach {
      //module.addDeserializer(it.cls, it.deserializer) // Type hassle
    }
    // Module order as in Jackson 2 (registerModule: Kotlin first, then this one, which wins).
    val mapper = PfJsonMapper.builder()
      .addModule(PfJsonMapper.kotlinModule())
      .enable(DeserializationFeature.ACCEPT_EMPTY_STRING_AS_NULL_OBJECT)
      .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
      .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, failOnUnknownJsonProperties) // Should be true in development mode!
      .fieldsOnly()
      .inclusion(JsonInclude.Include.NON_NULL)
      .addModule(module)
      .build()
    objectMapper = mapper
    return mapper
  }
}
