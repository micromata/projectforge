/////////////////////////////////////////////////////////////////////////////
//
// Project ProjectForge Community Edition
//         www.projectforge.org
//
// Copyright (C) 2001-2027 Micromata GmbH, Germany (www.micromata.com)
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

package org.projectforge.mail

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.common.logging.error
import org.apache.commons.lang3.StringUtils
import org.projectforge.business.configuration.ConfigurationService
import org.projectforge.business.configuration.DomainService
import org.projectforge.business.scripting.GroovyEngine
import org.projectforge.business.utils.HtmlHelper
import org.projectforge.common.i18n.UserException
import org.projectforge.framework.configuration.properties.ReloadableProperties
import org.projectforge.framework.i18n.I18nHelper.getLocalizedMessage
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.env.Environment
import org.springframework.stereotype.Service
import java.io.File
import java.util.*
import java.util.concurrent.CompletableFuture
import jakarta.activation.DataHandler
import jakarta.activation.DataSource
import jakarta.activation.MimetypesFileTypeMap
import jakarta.annotation.PostConstruct
import jakarta.mail.*
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import jakarta.mail.util.ByteArrayDataSource

private val log = KotlinLogging.logger {}

/**
 * Helper class for creating and transporting E-Mails. Groovy script is use-able for e-mail template mechanism.
 *
 * @author Kai Reinhard
 */
// Open needed for mocking.
@Service
open class SendMail : ReloadableProperties {
  @Autowired
  private lateinit var configurationService: ConfigurationService

  @Autowired
  private lateinit var domainService: DomainService

  /** Takes the mails instead of the mail server while [MailOutbox.active] (the Micromata Hub); lazy, no cycle. */
  @Autowired
  private lateinit var outboxes: ObjectProvider<MailOutbox>

  private val outbox: MailOutbox?
    get() = outboxes.orderedStream().filter { it.active }.findFirst().orElse(null)

  enum class Protocol {
    Plain, StartTLS, SSL;

    companion object {
      fun fromString(type: String?): Protocol {
        return when (type) {
          "StartTLS" -> StartTLS
          "SSL" -> SSL
          else -> Plain
        }
      }
    }
  }

  @Value("\${mail.session.pfmailsession.emailEnabled}")
  private var mailingEnabled: String? = null

  @Value("\${mail.session.pfmailsession.standardEmailSender}")
  var mailFromStandardEmailSender: String? = null
    private set

  /**
   * Mail protocol: Plain, StartTLS,SSL
   */
  @Value("\${mail.session.pfmailsession.encryption}")
  private var mailSmtpEncryptionProtocol: String? = null

  @Value("\${mail.session.pfmailsession.smtp.localhost}")
  private var mailLocalHost: String? = null

  @Value("\${mail.session.pfmailsession.smtp.host}")
  private var mailSmtpHost: String? = null

  @Value("\${mail.session.pfmailsession.smtp.port}")
  private var mailSmtpPort: String? = null

  @Value("\${mail.session.pfmailsession.smtp.auth}")
  private var mailSmtpAuth = false

  @Value("\${mail.session.pfmailsession.smtp.user}")
  private var mailSmtpUser: String? = null

  @Value("\${mail.session.pfmailsession.smtp.password}")
  private var mailSmtpPassword: String? = null

  /**
   * Milliseconds to wait for the connection to the SMTP server, 0 means: wait forever (the
   * JavaMail/Angus semantics). Without it the OS TCP timeout applies, which is more than a minute — far
   * too long for a mail sent inside a user's request (see [send] with `async = false`).
   */
  @Value("\${mail.session.pfmailsession.smtp.connectionTimeout:10000}")
  private var mailSmtpConnectionTimeout: String? = null

  /**
   * Milliseconds to wait for an answer of the SMTP server (socket read timeout), 0 means: wait forever.
   */
  @Value("\${mail.session.pfmailsession.smtp.timeout:10000}")
  private var mailSmtpTimeout: String? = null

  /**
   * Milliseconds to wait while writing to the SMTP server, 0 means: wait forever.
   */
  @Value("\${mail.session.pfmailsession.smtp.writeTimeout:10000}")
  private var mailSmtpWriteTimeout: String? = null

  private val random = Random()

  @PostConstruct
  private fun postConstruct() {
    log.info { info }
  }

  /** The session is built on every send (see [session]), so the mail server settings take effect without a restart. */
  override val reloadableKeys = listOf(MAIL_SESSION_PREFIX)

  override fun reload(environment: Environment) {
    fun get(key: String) = environment.getProperty("$MAIL_SESSION_PREFIX$key")
    mailingEnabled = get("emailEnabled")
    mailFromStandardEmailSender = get("standardEmailSender")
    mailSmtpEncryptionProtocol = get("encryption")
    mailLocalHost = get("smtp.localhost")
    mailSmtpHost = get("smtp.host")
    mailSmtpPort = get("smtp.port")
    mailSmtpAuth = get("smtp.auth") == "true"
    mailSmtpUser = get("smtp.user")
    mailSmtpPassword = get("smtp.password")
    mailSmtpConnectionTimeout = get("smtp.connectionTimeout")
    mailSmtpTimeout = get("smtp.timeout")
    mailSmtpWriteTimeout = get("smtp.writeTimeout")
    log.info { "Mail settings reloaded: $info" }
  }

  /**
   * Sends the message asynchronously, see [send].
   *
   * @param composedMessage the message to send
   * @param attachments     other attachments to add
   * @return see [send] — for this overload true only means that the sending was dispatched.
   * @throws UserException          if to address is not given.
   */
  fun send(
    composedMessage: Mail?,
    attachments: Collection<IMailAttachment>?
  ): Boolean {
    return send(composedMessage, null, attachments, true)
  }

  /**
   * @param composedMessage the message to send
   * @param icalContent     the ical content to add
   * @param attachments     other attachments to add
   * @param async           if true (the default), the message is handed to a [CompletableFuture] and this
   *                        method returns before anything was sent.
   * @return true if the message was sent (`async = false`) or handed over for sending (`async = true`),
   *         false if it was not even attempted: no message given, or mailing is not configured. Note that
   *         for `async = true` a failure of the sending itself can only be found in the log — nobody waits
   *         for the future. Pass `async = false` where the outcome has to be reported to the user.
   * @throws UserException          if to address is not given.
   * @throws MailSendException due to technical failures, for `async = false` only.
   */
  @JvmOverloads
  fun send(
    composedMessage: Mail?,
    icalContent: String? = null,
    attachments: Collection<IMailAttachment>? = null,
    async: Boolean = true
  ): Boolean {
    if (composedMessage == null) {
      log.error { "No message object of type org.projectforge.mail.Mail given. E-Mail not sent." }
      return false
    }
    if (suppressed.get() == true) {
      log.debug { "Sending of mails is suppressed in this thread. Mail is ignored: ${composedMessage.subject}" }
      return false
    }
    outbox?.let { outbox ->
      val to = composedMessage.to
      // A user without an address is a recipient of the outbox (it delivers to the user).
      if ((to == null || to.size == 0) && composedMessage.recipientUserIds.isEmpty()) {
        log.error(MailLogEvents.MISSING_RECIPIENT) { "No to address given. Mail not taken: $composedMessage" }
        throw UserException("mail.error.missingToAddress")
      }
      // Synchronously, async or not: a row of the database, written after the caller's commit.
      val start = System.currentTimeMillis()
      return try {
        outbox.take(composedMessage, icalContent, attachments).also { if (it) sendStats.recordSuccess(start) }
      } catch (ex: Exception) {
        sendStats.recordFailure(start, ex)
        log.error(MailLogEvents.SEND_FAILED, ex) { "While writing the message to the outbox: $composedMessage" }
        if (async) false else throw MailSendException(ex)
      }
    }
    if (!smtpConfigured) {
      log.error(MailLogEvents.NOT_CONFIGURED) { "Sending of mails is not configured. Mail is ignored: $composedMessage" }
      return false
    }
    val to = composedMessage.to
    if (to == null || to.size == 0) {
      log.error(MailLogEvents.MISSING_RECIPIENT) { "No to address given. Sending of mail cancelled: $composedMessage" }
      throw UserException("mail.error.missingToAddress")
    }
    if (async) {
      CompletableFuture.runAsync { sendIt(composedMessage, icalContent, attachments) }
    } else {
      sendIt(composedMessage, icalContent, attachments)
    }
    return true
  }

  /** The outcome of the mails sent since the start (problem dashboard). */
  val sendStats = MailSendStats()

  /** Whether a [MailOutbox] takes the mails (the Micromata Hub): it delivers to the users, an address isn't needed. */
  val outboxActive: Boolean
    get() = outbox != null

  /** Whether mails are sent: by the mail server, or taken by a [MailOutbox]. */
  val isConfigured: Boolean
    get() = outbox != null || smtpConfigured

  private val smtpConfigured: Boolean
    get() = this.mailingEnabled == "true" && !this.mailSmtpHost.isNullOrBlank()

  private val session: Session?
    get() {
      val properties = Properties()
      properties["mail.smtp.host"] = this.mailSmtpHost // Replace with your SMTP server
      properties["mail.smtp.port"] = this.mailSmtpPort ?: "25" // Replace with your SMTP server port
      properties["mail.smtp.auth"] = this.mailSmtpAuth // Enable authentication
      this.mailLocalHost
        ?.takeIf { it.isNotBlank() }
        ?.let { properties["mail.smtp.localhost"] = it.trim() } // FQDN setzen
      // properties["mail.smtp.starttls.enable"] = "true"
      // properties["mail.smtp.ssl.protocols"] = "TLSv1.2"

      // Bounds how long a synchronous send can block, see the fields' KDoc.
      properties["mail.smtp.connectiontimeout"] = this.mailSmtpConnectionTimeout ?: DEFAULT_TIMEOUT_MS
      properties["mail.smtp.timeout"] = this.mailSmtpTimeout ?: DEFAULT_TIMEOUT_MS
      properties["mail.smtp.writetimeout"] = this.mailSmtpWriteTimeout ?: DEFAULT_TIMEOUT_MS

      this.mailSmtpUser?.let { properties["mail.smtp.user"] = it }
      this.mailSmtpPassword?.let { properties["mail.smtp.password"] = it }
      when (Protocol.fromString(this.mailSmtpEncryptionProtocol)) {
        Protocol.StartTLS -> {
          properties["mail.smtp.starttls.enable"] = "true" // Enable TLS
        }

        Protocol.SSL -> {
          properties["mail.smtp.ssl.enable"] = "true" // Enable TLS
        }

        else -> {
        }
      }
      properties["mail.mime.charset"] = CHARSET
      mailFromStandardEmailSender
        ?.takeIf { it.isNotBlank() }
        ?.let { properties["mail.from"] = it.trim() }
      // properties.put("mail.debug", java.lang.Boolean.toString(smptDebug))

      // Create a mail session
      return Session.getInstance(properties)
    }

  private fun sendIt(
    composedMessage: Mail, icalContent: String?,
    attachments: Collection<IMailAttachment>?
  ) {
    log.info { "Start sending e-mail message: " + StringUtils.join(composedMessage.to, ", ") }
    val start = System.currentTimeMillis()
    try {
      val message = createMimeMessage(composedMessage, icalContent, attachments)
      if (testMode) {
        log.info { "Test mode, do not really send e-mails (OK only for test cases)." }
      } else {
        Transport.send(message)
      }
    } catch (ex: Exception) {
      sendStats.recordFailure(start, ex)
      log.error(MailLogEvents.SEND_FAILED, ex) { "While creating and sending message: $composedMessage" }
      throw MailSendException(ex)
    }
    sendStats.recordSuccess(start)
    log.info { "E-Mail successfully sent: $composedMessage" }
  }

  /**
   * Builds the MIME message as [send] transports it, without sending it. A mail server isn't needed for this,
   * so it may also be used to export a mail, e.g. as an .eml file by [MimeMessage.writeTo].
   */
  @Throws(MessagingException::class)
  fun createMimeMessage(
    composedMessage: Mail,
    icalContent: String? = null,
    attachments: Collection<IMailAttachment>? = null,
  ): MimeMessage {
    val message = MimeMessage(session)
    if (composedMessage.from != null) {
      message.setFrom(InternetAddress(composedMessage.from))
    } else {
      mailFromStandardEmailSender
        ?.takeIf { it.isNotBlank() }
        ?.let { message.setFrom(InternetAddress(it)) }
        ?: message.setFrom()
    }
    message.setRecipients(
      Message.RecipientType.TO,
      composedMessage.to.toTypedArray<Address>()
    )
    if (!composedMessage.cc.isNullOrEmpty()) {
      message.setRecipients(
        Message.RecipientType.CC,
        composedMessage.cc.toTypedArray<Address>()
      )
    }
    //message.setHeader("Return-Path", "")
    //message.setHeader("Reply-To", "")
    val subject = composedMessage.subject
    message.setSubject(subject, CHARSET)
    message.sentDate = Date()
    val logo = inlineLogo?.takeIf {
      composedMessage.contentType == Mail.CONTENTTYPE_HTML && composedMessage.content?.contains(LOGO_CID_URL) == true
    }
    if (StringUtils.isBlank(icalContent) && attachments == null && logo == null) {
      // create message without attachments
      if (composedMessage.contentType != null) {
        message.setText(composedMessage.content, composedMessage.charset, composedMessage.contentType)
      } else {
        message.setText(composedMessage.content, CHARSET)
      }
      // message.setContent("Dies ist eine einfache Testnachricht.", "text/plain; charset=UTF-8");
      // message.setText("Einfache Textnachricht")
    } else {
      // create message with attachments
      val mp = createMailAttachmentContent(message, composedMessage, icalContent, attachments, CHARSET, logo)
      message.setContent(mp)
    }
    message.saveChanges() // don't forget this
    return message
  }

  @Throws(MessagingException::class)
  private fun createMailAttachmentContent(
    message: MimeMessage, composedMessage: Mail, icalContent: String?,
    attachments: Collection<IMailAttachment>?,
    charset: String,
    logo: File? = null,
  ): MimeMultipart {
    // create and fill the first message part
    val mbp1 = MimeBodyPart()
    var type: String? = "text/"
    if (StringUtils.isNotBlank(composedMessage.contentType)) {
      type += composedMessage.contentType
      type += "; charset="
      type += composedMessage.charset
    } else {
      type = "text/html; charset="
      type += charset
    }
    mbp1.setContent(composedMessage.content, type)
    mbp1.setHeader("Content-Transfer-Encoding", "8bit")
    val related = logo?.let { createRelatedContent(mbp1, it) }
    if (related != null && StringUtils.isBlank(icalContent) && attachments.isNullOrEmpty()) {
      return related
    }
    // create the Multipart and its parts to it
    val mp = MimeMultipart()
    mp.addBodyPart(related?.let { MimeBodyPart().also { part -> part.setContent(it) } } ?: mbp1)
    if (StringUtils.isNotBlank(icalContent)) {
      message.addHeaderLine("method=REQUEST")
      message.addHeaderLine("charset=UTF-8")
      message.addHeaderLine("component=VEVENT")
      val icalBodyPart = MimeBodyPart()
      icalBodyPart.setHeader("Content-Class", "urn:content-  classes:calendarmessage")
      icalBodyPart.setHeader("Content-ID", "calendar_message")
      icalBodyPart.dataHandler = DataHandler(
        ByteArrayDataSource(icalContent!!.toByteArray(), "text/calendar")
      )
      val s = Integer.toString(random.nextInt(Int.MAX_VALUE))
      icalBodyPart.fileName = "ICal-$s.ics"
      mp.addBodyPart(icalBodyPart)
    }
    if (attachments != null && !attachments.isEmpty()) {
      // create an Array of message parts for Attachments
      val mbp = arrayOfNulls<MimeBodyPart>(attachments.size)
      // remember you can extend this functionality with META-INF/mime.types
      // See http://docs.oracle.com/javaee/5/api/jakarta.activationl/MimetypesFileTypeMap.html
      val mimeTypesMap = MimetypesFileTypeMap()
      var i = 0
      for (attachment in attachments) {
        // create the next message part
        mbp[i] = MimeBodyPart()
        // only by file name
        var mimeType = mimeTypesMap.getContentType(attachment.filename)
        if (StringUtils.isBlank(mimeType)) {
          mimeType = "application/octet-stream"
        }
        // attach the file to the message
        val ds: DataSource = ByteArrayDataSource(attachment.content, mimeType)
        mbp[i]!!.dataHandler = DataHandler(ds)
        mbp[i]!!.fileName = attachment.filename
        mp.addBodyPart(mbp[i])
        i++
      }
    }
    return mp
  }

  /**
   * The html body together with the logo as inline image, referenced by [LOGO_CID_URL] (multipart/related). So
   * mail clients show the logo without loading it from the server, which many of them block by default.
   */
  private fun createRelatedContent(htmlPart: MimeBodyPart, logo: File): MimeMultipart {
    val related = MimeMultipart("related")
    related.addBodyPart(htmlPart)
    val logoPart = MimeBodyPart()
    val extension = logo.extension.lowercase()
    logoPart.dataHandler = DataHandler(ByteArrayDataSource(logo.readBytes(), INLINE_LOGO_TYPES[extension]))
    logoPart.contentID = "<$LOGO_CONTENT_ID>"
    logoPart.disposition = Part.INLINE
    logoPart.fileName = "logo.$extension"
    related.addBodyPart(logoPart)
    return related
  }

  /**
   * The configured logo, if it may be embedded in mails (png, jpg or gif), see [createRelatedContent].
   */
  private val inlineLogo: File?
    get() = configurationService.logoFileObject?.takeIf {
      configurationService.isLogoFileValid && INLINE_LOGO_TYPES.containsKey(it.extension.lowercase())
    }

  /**
   * @param composedMessage
   * @param groovyTemplate
   * @param data
   * @param title Title is put in the data map and may be received inside the mail template.
   * @param locale Locale of the mail, if no recipient is given (e.g. mails to a configured address). The locale of
   * the recipient has precedence.
   * @see GroovyEngine.executeTemplateFile
   */
  @JvmOverloads
  fun renderGroovyTemplate(
    composedMessage: Mail, groovyTemplate: String,
    data: MutableMap<String, Any?>,
    title: String,
    recipient: PFUserDO?,
    locale: Locale? = null,
  ): String {
    prepare(composedMessage, data, title, recipient)
    log.debug { "groovyTemplate=$groovyTemplate" }
    val engine = GroovyEngine(
      configurationService, data, recipient?.locale ?: locale,
      recipient?.timeZone
    )
    return engine.executeTemplateFile(groovyTemplate)
  }

  /*
  fun renderKotlinTemplate(
    composedMessage: Mail, kotlinTemplate: String,
    data: MutableMap<String, Any?>,
    title: String,
    recipient: PFUserDO
  ): String {
    prepare(composedMessage, data, title, recipient)
    log.debug("kotlinTemplate=$kotlinTemplate")
    val engine = MyKotlinScriptEngineFactory().scriptEngine
    val bindings = engine.createBindings()
    data.forEach {
      bindings[it.key] = it.value
    }
    try {
      return engine.eval(kotlinTemplate, bindings)
    } catch (ex: Exception) {
      log.info("Exception on Kotlin script execution: ${ex.message}", ex)
      scriptExecutionResult.exception = ex
    }
    return scriptExecutionResult
    return engine.executeTemplateFile(kotlinTemplate)
  } */

  private fun prepare(
    composedMessage: Mail,
    data: MutableMap<String, Any?>,
    title: String,
    recipient: PFUserDO?
  ) {
    val user = ThreadLocalUserContext.loggedInUser
    data["createdLabel"] = getLocalizedMessage(user, "created")
    user?.let {
      data["loggedInUser"] = it
    }
    data["title"] = title
    if (recipient != null) {
      data["recipient"] = recipient
    }
    data["msg"] = composedMessage
    data["baseUrl"] = buildUrl("")
    if (inlineLogo != null) {
      // Embedded by createMimeMessage.
      data["logoUrl"] = LOGO_CID_URL
    } else if (configurationService.isLogoFileValid) {
      val logoBasename = configurationService.syntheticLogoName
      data["logoUrl"] = buildUrl("rsPublic/$logoBasename")
    }
  }

  fun buildUrl(subPath: String?): String {
    return domainService.getDomain(subPath)
  }

  private val info: String
    get() {
      if (!smtpConfigured) {
        return "SendMail isn't configured. No host configured in projectforge.properties."
      }
      val sb = StringBuilder()
      sb.append(
        "SendMail configured with host='$mailSmtpHost', protocol='${
          Protocol.fromString(
            mailSmtpEncryptionProtocol
          )
        }', auth=$mailSmtpAuth, port=$mailSmtpPort, from='$mailFromStandardEmailSender'" +
            ", connectionTimeout=${mailSmtpConnectionTimeout ?: DEFAULT_TIMEOUT_MS}" +
            ", timeout=${mailSmtpTimeout ?: DEFAULT_TIMEOUT_MS}" +
            ", writeTimeout=${mailSmtpWriteTimeout ?: DEFAULT_TIMEOUT_MS}"
      )
      mailSmtpUser?.let {
        if (it.isNotBlank()) {
          sb.append(", user='$it'")
        }
      }
      mailSmtpPassword?.let {
        if (it.isNotBlank()) {
          sb.append(", password='***'")
        }
      }
      return sb.toString()
    }

  companion object {
    private val suppressed = ThreadLocal<Boolean>()

    /**
     * Runs [block] without sending any mail from the current thread, e.g. while the test data of the setup are
     * inserted (the DAOs would notify the sample users of their vacations otherwise). [send] returns false then,
     * as if mailing weren't configured.
     */
    fun <T> withoutMails(block: () -> T): T {
      val previous = suppressed.get()
      suppressed.set(true)
      try {
        return block()
      } finally {
        if (previous == null) suppressed.remove() else suppressed.set(previous)
      }
    }

    private const val STANDARD_SUBJECT_PREFIX = "[ProjectForge] "

    private const val CHARSET = "UTF-8"

    private const val LOGO_CONTENT_ID = "logo@projectforge"

    /** Url of the logo inside the mail templates, if the logo is embedded, see [createRelatedContent]. */
    const val LOGO_CID_URL = "cid:$LOGO_CONTENT_ID"

    private val INLINE_LOGO_TYPES = mapOf(
      "png" to "image/png",
      "jpg" to "image/jpeg",
      "jpeg" to "image/jpeg",
      "gif" to "image/gif",
    )

    /** Fallback for the three SMTP timeouts, used when the property is not set at all. */
    private const val DEFAULT_TIMEOUT_MS = "10000"

    private const val MAIL_SESSION_PREFIX = "mail.session.pfmailsession."

    /**
     * Get the ProjectForge standard subject: "[ProjectForge] ..."
     *
     * @param subject
     */
    @JvmStatic
    fun getProjectForgeSubject(subject: String): String {
      return STANDARD_SUBJECT_PREFIX + subject
    }

    /** The user's name as HTML, linked to the mail address if given (both escaped). */
    fun formatUserWithMail(name: String, mail: String?): String {
      val escapedName = HtmlHelper.escapeHtml(name)
      return if (mail == null) {
        escapedName
      } else "<a href=\"mailto:${HtmlHelper.escapeHtml(mail)}\">$escapedName</a>"
    }

    private var testMode = false

    @JvmStatic
    fun internalSetTestMode() {
      testMode = true
    }
  }
}
