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

package org.projectforge.business.configuration

import io.github.oshai.kotlinlogging.KotlinLogging
import org.apache.commons.io.IOUtils
import org.apache.commons.lang3.StringUtils
import org.projectforge.ProjectForgeApp
import com.fasterxml.jackson.core.type.TypeReference
import org.projectforge.business.fibu.kost.AccountingConfig
import org.projectforge.business.fibu.kost.AccountingConfigValidator
import org.projectforge.business.orga.ContractType
import org.projectforge.framework.calendar.HolidaysConfig
import org.projectforge.framework.i18n.translateMsg
import org.projectforge.framework.json.JsonUtils
import org.projectforge.jira.JiraConfig
import org.projectforge.framework.configuration.*
import org.projectforge.framework.configuration.entities.ConfigurationDO
import org.projectforge.framework.configuration.properties.ReloadableProperties
import org.projectforge.framework.time.PFDay
import org.projectforge.framework.time.TimeNotation
import org.projectforge.framework.utils.StringComparator
import org.projectforge.common.FileUtils
import org.projectforge.mail.SendMail
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationContext
import org.springframework.core.env.Environment
import org.springframework.core.io.Resource
import org.springframework.stereotype.Service
import java.io.*
import java.nio.file.Paths
import java.security.KeyStore
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.util.*
import jakarta.annotation.PostConstruct
import org.projectforge.framework.persistence.jpa.PfPersistenceService
import javax.net.ssl.*

private val log = KotlinLogging.logger {}

@Service
open class ConfigurationService : ReloadableProperties {
  @Autowired
  private lateinit var applicationContext: ApplicationContext

  @Autowired
  private lateinit var configDao: ConfigurationDao

  @Autowired
  private lateinit var persistenceService: PfPersistenceService

  @Autowired
  private lateinit var sendMail: SendMail

  @Value("\${projectforge.base.dir}")
  open lateinit var applicationHomeDir: String

  @Value("\${projectforge.support.mail}")
  open var pfSupportMailAddress: String? = null
    protected set

  /**
   * Resource directory relative to application's home (default 'resources').
   */
  @Value("\${projectforge.resourcesDirectory}")
  open lateinit var resourceDirName: String
    protected set

  /**
   * If true, the http session id and the ssl session id (both truncated due to security reasons) are displayed in the log files.
   */
  @Value("\${projectforge.logSessionIds}")
  open var logSessionIds: Boolean? = null
    protected set

  open var usersSSLSocketFactory: SSLSocketFactory? = null
    protected set

  /**
   * For additional certificates you can set the file name of the jssecert file in your ProjectForge home
   * directory. <br></br>
   * If given then the key-store file is used.
   */
  @Value("\${projectforge.keystoreFile}")
  private var keystoreFileName: String? = null

  @Value("\${projectforge.keystorePassphrase}")
  private var keystorePassphrase: String? = null

  /**
   * Default value: "resources/fonts" (absolute path).
   *
   * @return the fontsDirectory
   */
  @Value("\${projectforge.fontsDirectory}")
  open var fontsDir: String? = null
    protected set

  /**
   * For direct calls all numbers beginning with the this number will be stripped, e. g. for 0123456789: 012345678923 ->
   * 23. So internal calls are supported.
   */
  @Value("\${projectforge.telephoneSystemNumber}")
  open var telephoneSystemNumber: String? = null
    protected set

  /**
   * The reverse phone lookup service verifies the key given as parameter to the servlet call against this key. The key
   * should be an alpha numeric random value with at least 6 characters for security reasons.
   *
   * @return the receivePhoneLookupKey
   */
  @Value("\${projectforge.phoneLookupKey}")
  open var phoneLookupKey: String? = null
    protected set

  /**
   * @return the securityConfig
   */
  @Autowired
  open lateinit var securityConfig: SecurityConfig
    protected set

  /**
   * At default, an access log file will be written including all suspicious web access urls. You may define here
   * 'ALL' for logging all request urls or 'NONE' for logging no access (not recommended in productive environments).
   * @see LoggingFilter
   */
  @Value("\${projectforge.accessLogConfig}")
  open var accessLogConfiguration: String? = null
    protected set

  /**
   * If configured then this logo file is used for displaying at the top of the navigation menu.
   *
   * @return The path of the configured logo (relative to the image dir of the application's resource path, at default:
   * '&lt;app-home&gt;/resources/images').
   */
  @Value("\${projectforge.logoFile}")
  open var logoFileName: String? = null
    protected set

  /**
   * Optional dark-mode variant of [logoFileName]. The Next.js client shows it while the dark theme is active
   * and falls back to the light logo where this is unset. Empty by default, so existing configurations keep
   * working without the property.
   */
  @Value("\${projectforge.logoFileDark:}")
  open var logoFileNameDark: String? = null
    protected set

  /** Raw value of `projectforge.logoHeight`, see [logoHeight]. */
  @Value("\${projectforge.logoHeight:}")
  open var logoHeightString: String? = null
    protected set

  /**
   * Height in px of the logo in the header of the web app (`projectforge.logoHeight`), clamped to
   * [MIN_LOGO_HEIGHT]..[MAX_LOGO_HEIGHT] (the header row is 48 px high). Null if unset or invalid: the client
   * then uses its default.
   */
  open val logoHeight: Int?
    get() {
      val value = logoHeightString?.trim()
      if (value.isNullOrEmpty()) {
        return null
      }
      val height = value.toIntOrNull()
      if (height == null) {
        log.warn { "Invalid value '$value' of projectforge.logoHeight, a number of pixels is expected. Ignoring." }
        return null
      }
      return height.coerceIn(MIN_LOGO_HEIGHT, MAX_LOGO_HEIGHT)
    }

  /**
   * Optional icon of the installation (`projectforge.faviconFile`), shown instead of the bundled one in the browser
   * tab (a png also on the home screen), so that several installations can be told apart. A png (square) is scaled to
   * all icon sizes, an ico is served as `/favicon.ico` only. Absolute or relative to the image dir, as [logoFileName].
   */
  @Value("\${projectforge.faviconFile:}")
  open var faviconFileName: String? = null
    protected set

  /** The resolved [faviconFileName], or null if unset. */
  open var faviconFileObject: File? = null
    get() {
      if (field != null) {
        return field
      }
      field = resolveLogoFile(faviconFileName)
      return field
    }
    protected set

  /**
   * Default is €
   */
  @Value("\${projectforge.currencySymbol}")
  open var currencySymbol: String? = null

  /**
   * Default is EUR (used by JavaScript-React-Client).
   */
  @Value("\${projectforge.currency}")
  open var currency: String? = null

  @Value("\${projectforge.defaultLocale}")
  open var defaultLocale: Locale? = null

  @Value("\${projectforge.defaultTimeNotation}")
  open var defaultTimeNotation: TimeNotation? = null
    protected set

  @Value("\${projectforge.defaultFirstDayOfWeek}")
  open var defaultFirstDayOfWeek: DayOfWeek? = null

  @Value("\${projectforge.minimalDaysInFirstWeek}")
  open var minimalDaysInFirstWeek: Int? = null

  @Value("\${projectforge.excelPaperSize}")
  open var excelPaperSize: String? = null
    protected set

  @Value("\${pf.config.security.teamCalCryptPassword}")
  open var teamCalCryptPassword: String? = null
    protected set


  @Value("\${projectforge.login.handlerClass}")
  open var loginHandlerClass: String? = null
    protected set

  @Value("\${projectforge.max-file-size.datev}")
  open var maxFileSizeDatev: String? = null
    protected set

  @Value("\${projectforge.max-file-size.xml-dump-import}")
  open var maxFileSizeXmlDumpImport: String? = null

  /** See [ApplicationDirectories]. */
  @Value("\${projectforge.dir.work:}")
  private var workDir: String? = null

  @Value("\${projectforge.dir.tmp:}")
  private var tmpDir: String? = null

  @Value("\${projectforge.dir.backup:}")
  private var backupDir: String? = null

  /**
   * The customized logo of the web app takes effect without a restart: it is read on every use (LogoServiceRest, the
   * system status, mails, pdf exports), only the resolved files are cached and dropped here.
   */
  override val reloadableKeys = listOf(
    LOGO_FILE_KEY, LOGO_FILE_DARK_KEY, LOGO_HEIGHT_KEY, FAVICON_FILE_KEY,
    CURRENCY_SYMBOL_KEY, CURRENCY_KEY, DEFAULT_LOCALE_KEY, DEFAULT_TIME_NOTATION_KEY, DEFAULT_FIRST_DAY_OF_WEEK_KEY,
  )

  override fun reload(environment: Environment) {
    // The regional settings are read on every use (static caches are reset below), so they take effect immediately:
    environment.getProperty(CURRENCY_SYMBOL_KEY)?.let { currencySymbol = fixMojibake(it) }
    environment.getProperty(CURRENCY_KEY)?.let { currency = it }
    environment.getProperty(DEFAULT_LOCALE_KEY, Locale::class.java)?.let { defaultLocale = it }
    environment.getProperty(DEFAULT_TIME_NOTATION_KEY, TimeNotation::class.java)?.let { defaultTimeNotation = it }
    environment.getProperty(DEFAULT_FIRST_DAY_OF_WEEK_KEY, DayOfWeek::class.java)?.let { defaultFirstDayOfWeek = it }
    PFDay.resetWeekFields()
    StringComparator.resetDefaultCollator()
    logoFileName = environment.getProperty(LOGO_FILE_KEY)
    logoFileNameDark = environment.getProperty(LOGO_FILE_DARK_KEY, "")
    logoHeightString = environment.getProperty(LOGO_HEIGHT_KEY, "")
    faviconFileName = environment.getProperty(FAVICON_FILE_KEY, "")
    logoFileObject = null
    logoFileObjectDark = null
    faviconFileObject = null
  }

  @PostConstruct
  private fun init() {
    ConfigurationServiceAccessor.setConfigurationService(this)
    currencySymbol = fixMojibake(currencySymbol)
    staticApplicationHomeDir = applicationHomeDir
    ensureDir(File(applicationHomeDir))
    ConfigXmlMigration.init(applicationHomeDir)
    val directories = ConfigXmlMigration.takeOverDirectories(
      applicationHomeDir,
      mapOf(
        ApplicationDirectories.Dir.WORK to workDir,
        ApplicationDirectories.Dir.TMP to tmpDir,
        ApplicationDirectories.Dir.BACKUP to backupDir,
      ),
    )
    ApplicationDirectories.init(applicationHomeDir, directories)
    ConfigurationJsonValidators.registerType(ConfigurationParam.HOLIDAYS, HolidaysConfig.typeReference, HolidaysConfig::validate)
    ConfigurationJsonValidators.registerType(ConfigurationParam.JIRA, object : TypeReference<JiraConfig>() {}, JiraConfig::validate)
    ConfigurationJsonValidators.registerType(ConfigurationParam.CONTRACT_TYPES, contractTypesTypeReference, ::validateContractTypes)
    ConfigurationJsonValidators.registerType(
      ConfigurationParam.FIBU_ACCOUNTING,
      object : TypeReference<AccountingConfig>() {},
      AccountingConfigValidator::validate,
    )
    if (StringUtils.isBlank(resourceDirName)) {
      resourceDirName = DEFAULT_RESOURCES_DIR
    }
    if (!System.getProperty(ProjectForgeApp.DOCKER_MODE).isNullOrBlank()) {
      // Check environment.sh script
      val workingDir = File(applicationHomeDir)
      val environmentFile = File(workingDir, ENVIRONMENT_FILE)
      if (!environmentFile.exists()) {
        log.info { "Creating environment file for java options (docker): ${environmentFile.absolutePath}" }
        environmentFile.writeText(ENVIRONMENT_FILE_INITIAL_CONTENT)
      }
    }
    resourceDirName = FileUtils.getAbsolutePath(applicationHomeDir, resourceDirName)
    ensureDir(File(resourceDirName))
    if (StringUtils.isBlank(fontsDir)) {
      fontsDir = DEFAULT_FONTS_DIR
    }
    fontsDir = FileUtils.getAbsolutePath(applicationHomeDir, fontsDir ?: DEFAULT_FONTS_DIR)
    ensureDir(File(fontsDir))
    val pluginsDir = FileUtils.getAbsolutePath(applicationHomeDir, "plugins")
    ensureDir(File(pluginsDir))
    setupKeyStores()
    Configuration(this, persistenceService)
  }

  /**
   * Tries to get the given filename from the application's resource dir (file system). If not exist, the content will
   * be taken as resource input stream. Calls getInputStream(filename) and converts input stream to String.
   *
   * @param filename Filename (can include relative path settings): "test.xsl", "fo-styles/doit.xsl".
   * @return Object[2]: First value is the content as string and second value is the url in external form.
   * @see .getResourceAsInputStream
   */
  open fun getResourceContentAsString(filename: String): Array<Any?> {
    val result = getResourceAsInputStream(filename)
    (result[0] as InputStream?).use {
      try {
        result[0] = IOUtils.toString(it, "UTF-8")
      } catch (ex: IOException) {
        log.error(ex) { ex.message }
      }
    }
    return result
  }

  /**
   * PLEASE NOTE: Don't forget to close the returned InputStream for avoiding leaked resources!!!<br></br>
   * Tries to get the given filename from the application's resource dir (file system). If not exist, the input stream
   * will be taken as resource input stream.
   *
   * @param filename Filename (can include relative path settings): "test.xsl", "fo-styles/doit.xsl".
   * @return Object[2]: First value is the InputStream and second value is the url in external form.
   */
  open fun getResourceAsInputStream(filename: String): Array<Any?> {
    var inputStream: InputStream? = null
    var path: String? = null
    val base = File(resourceDirName)
    if (base.isDirectory) {
      val file = File(base, filename)
      if (!file.exists()) {
        showNonExistingMessage(file, false)
      } else {
        try {
          inputStream = FileInputStream(file)
          path = file.toURI().toString()
        } catch (ex: FileNotFoundException) {
          log.error(ex) { file.absoluteFile.toString() + ": " + ex.message } // Should not occur.
          inputStream = null
        }
        showExistingMessage(file, false)
      }
    }
    if (inputStream == null) {
      val cLoader = javaClass.classLoader
      val url = cLoader.getResource(filename)
      if (url != null) {
        path = url.toExternalForm()
      }
      inputStream = cLoader.getResourceAsStream(filename)
    }
    if (inputStream == null) {
      log.error { "File '" + filename + "' not found (neither in file system under '" + base.absolutePath +
            "' nor in resource!)" }
    }
    val result = arrayOfNulls<Any>(2)
    result[0] = inputStream
    result[1] = path
    return result
  }

  /**
   * @return true if at least a send mail host is given, otherwise false.
   */
  open val isSendMailConfigured: Boolean
    get() = sendMail.isConfigured

  /** The types of contracts (configuration parameter orga.contractTypes), empty if not configured. */
  open val contractTypes: List<ContractType>
    get() {
      val json = ConfigurationJsonValues.get(ConfigurationParam.CONTRACT_TYPES)
      if (json.isNullOrBlank()) {
        return emptyList()
      }
      return try {
        (JsonUtils.fromJson(json, contractTypesTypeReference, failOnUnknownProps = false) ?: emptyList())
          .map { ContractType().setValue(it.value?.trim()).setLabel(it.label?.trim()) }
      } catch (ex: Exception) {
        log.warn { "Contract types: configuration (orga.contractTypes) not readable: ${ex.message}" }
        emptyList()
      }
    }
  open val isSecurityConfigured: Boolean
    get() = StringUtils.isNotBlank(securityConfig.passwordPepper)

  /**
   * @param dir The directory name.
   * @param filename The filename of the resource dir officeTemplates.
   * @param resourceFilename The filename of the resource dir officeTemplates inside classpath, if differ from filename.
   */
  open fun getTemplateFile(dir: String, filename: String, resourceFilename: String = filename): Resource? {
    var resource: Resource? = applicationContext.getResource("file://$resourceDirName/officeTemplates/$filename")
    if (resource == null || !resource.exists()) {
      resource = applicationContext.getResource("classpath:officeTemplates/$resourceFilename")
    }
    log.info { "Using file '${resource.toString()}...'" }
    return resource
  }

  /**
   * @param filename The filename of the resource dir officeTemplates.
   * @param resourceFilename The filename of the resource dir officeTemplates inside classpath, if differ from filename.
   */
  open fun getOfficeTemplateFile(filename: String, resourceFilename: String = filename): Resource? {
    return getTemplateFile("officeTemplates", filename, resourceFilename)
  }

  private fun setupKeyStores() {
    if (!StringUtils.isBlank(keystoreFileName)) {
      try {
        var keystoreFile = File(keystoreFileName)
        if (!keystoreFile.canRead()) {
          keystoreFile = File(applicationHomeDir, keystoreFileName)
        }
        if (!keystoreFile.canRead()) {
          log.warn { "Can't read keystore file: $keystoreFile" }
          return
        }
        val inputStream: InputStream = FileInputStream(keystoreFile)
        usersSSLSocketFactory = createSSLSocketFactory(inputStream, keystorePassphrase ?: "")
        log.info { "Keystore successfully read from file: " + keystoreFile.absolutePath }
      } catch (ex: Throwable) {
        log.error { "Could not initialize your key store (see error message below)!" }
        log.error(ex) { ex.message }
      }
    }
  }

  @Throws(Exception::class)
  private fun createSSLSocketFactory(inputStream: InputStream, passphrase: String): SSLSocketFactory {
    val ks = KeyStore.getInstance(KeyStore.getDefaultType())
    ks.load(inputStream, passphrase.toCharArray())
    inputStream.close()
    val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
    tmf.init(ks)
    val defaultTrustManager = tmf.trustManagers[0] as X509TrustManager
    val context = SSLContext.getInstance("TLS")
    context.init(null, arrayOf<TrustManager>(defaultTrustManager), null)
    return context.socketFactory
  }

  private fun ensureDir(dir: File): Boolean {
    if (!dir.exists()) {
      log.info { "Creating directory $dir" }
      dir.mkdir()
    }
    if (!dir.canRead()) {
      log.error { "Can't create directory: $dir" }
      return false
    }
    return true
  }

  open fun getDaoValue(parameter: IConfigurationParam, configurationDO: ConfigurationDO?): Any? {
    return configDao.getValue(parameter, configurationDO)
  }

  open fun daoInternalLoadAll(): List<ConfigurationDO> {
    return configDao.selectAll(checkAccess = false)
  }

  open val timezone: TimeZone?
    get() {
      val configurationDO = configDao.getEntry(ConfigurationParam.DEFAULT_TIMEZONE)
      return if (configurationDO != null) {
        configurationDO.timeZone
      } else {
        log.error { "No timezone configured in db configuration. Return default timezone." }
        TimeZone.getDefault()
      }
    }

  open val timesheetNoteSavingsByAI: String?
    get() {
      return configDao.getEntry(ConfigurationParam.TIMESHEET_NOTE_SAVINGS_BY_AI)?.stringValue
    }

  /**
   * Number of past days the first run of the nightly job books approved vacation as time sheets for (at most
   * [MAX_VACATION_AUTO_BOOKING_DAYS]; later runs catch up from the last successful one on, see
   * [org.projectforge.business.timesheet.VacationTimesheetAutoBookingJob]), 0 if disabled (not configured).
   */
  open val vacationAutoBookingDays: Int
    get() {
      val days = configDao.getEntry(ConfigurationParam.TIMESHEET_VACATION_AUTO_BOOKING_DAYS)?.longValue ?: 0L
      return days.coerceIn(0L, MAX_VACATION_AUTO_BOOKING_DAYS).toInt()
    }

  /**
   * 31.03. of the given year, if not configured different. This date determine when vacation days of an employee
   * from the last year will be invalid, if not used.
   */
  open fun getEndOfCarryVacationOfPreviousYear(year: Int): LocalDate {
    var day = 31
    var month = 3 // March, 1 based, 1-January, ..., 12-December.
    // Read from the (hourly-refreshed) Configuration cache, not directly via ConfigurationDao: this method
    // is called once per employee while calculating vacation stats (e.g. the salary Excel export builds one
    // MonthlyEmployeeReport per employee), so a direct DB read is an N+1 select (T_CONFIGURATION by parameter
    // per row). The cache already holds every ConfigurationParam value.
    val dayMonthString = Configuration.instance.getStringValue(ConfigurationParam.END_DATE_VACATION_LAST_YEAR)
    if (!dayMonthString.isNullOrBlank()) {
      val dayMonthParts = dayMonthString.split("\\.".toRegex()).toTypedArray()
      try {
        month = dayMonthParts[1].toInt()
        day = dayMonthParts[0].toInt()
      } catch (e: NumberFormatException) {
        log.error { "Error while parsing ConfigurationParam.END_DATE_VACATION_LASTR_YEAR: $dayMonthString" }
        day = 31
        month = 3 // March
      }
    }
    return LocalDate.of(year, Month.JANUARY, 1).withMonth(month).withDayOfMonth(day)
  }

  open val hREmailadress: String?
    get() {
      val hrMailaddress = configDao.getEntry(ConfigurationParam.HR_MAILADDRESS)
      return hrMailaddress?.stringValue
    }

  // this could happen if the database is not initialized (during projectforge initial setup)
  open val minPasswordLength: Int
    get() {
      try {
        val minPwLenEntry = configDao.getEntry(ConfigurationParam.MIN_PASSWORD_LENGTH)
        if (minPwLenEntry != null) {
          val minPwLenValue = minPwLenEntry.longValue?.toInt()
          if (minPwLenValue != null) {
            return minPwLenValue
          }
        }
      } catch (e: RuntimeException) {
        // this could happen if the database is not initialized (during projectforge initial setup)
        log.warn(e) { "Exception while getting the min password length configuration." }
      }
      return ConfigurationParam.MIN_PASSWORD_LENGTH.defaultLongValue.toInt()
    }

  /**
   * The number of character classes (uppercase, lowercase, digit, special character) a password must contain, 0-4.
   */
  open val passwordMinCharacterClasses: Int
    get() {
      try {
        configDao.getEntry(ConfigurationParam.PASSWORD_MIN_CHARACTER_CLASSES)?.longValue?.let {
          return it.toInt().coerceIn(0, 4)
        }
      } catch (e: RuntimeException) {
        // this could happen if the database is not initialized (during projectforge initial setup)
        log.warn(e) { "Exception while getting the min password character classes configuration." }
      }
      return ConfigurationParam.PASSWORD_MIN_CHARACTER_CLASSES.defaultLongValue.toInt()
    }

  // this could happen if the database is not initialized (during projectforge initial setup)
  open val flagCheckPasswordChange: Boolean
    get() {
      try {
        val flagCheckPwChangeConf = configDao.getEntry(ConfigurationParam.PASSWORD_FLAG_CHECK_CHANGE)
        if (flagCheckPwChangeConf != null) {
          val flagCheckPwChange = flagCheckPwChangeConf.booleanValue
          if (flagCheckPwChange != null) {
            return flagCheckPwChange
          }
        }
      } catch (e: RuntimeException) {
        // this could happen if the database is not initialized (during projectforge initial setup)
        log.warn(e) { "Exception while getting configuration flag - password change requirement." }
      }
      return ConfigurationParam.PASSWORD_FLAG_CHECK_CHANGE.defaultBooleanValue
    }
  open val isLogoFileValid: Boolean
    get() {
      val logoFile = logoFileObject
      return logoFile != null && logoFile.canRead() && logoFile.isFile
    }

  open val isLogoFileDarkValid: Boolean
    get() {
      val logoFile = logoFileObjectDark
      return logoFile != null && logoFile.canRead() && logoFile.isFile
    }

  open val syntheticLogoName: String?
    get() = syntheticLogoNameFor(logoFileName, "logo")

  /**
   * Synthetic name of the dark logo (`logoDark.<ext>`), so that [org.projectforge.rest.pub.LogoServiceRest] can
   * serve it under a stable url independent of the configured file name.
   */
  open val syntheticLogoNameDark: String?
    get() = syntheticLogoNameFor(logoFileNameDark, "logoDark")

  open var logoFileObject: File? = null
    get() {
      if (field != null) {
        return field
      }
      field = resolveLogoFile(logoFileName)
      return field
    }
    protected set

  open var logoFileObjectDark: File? = null
    get() {
      if (field != null) {
        return field
      }
      field = resolveLogoFile(logoFileNameDark)
      return field
    }
    protected set

  /** Maps a configured logo file name to its stable download name `<baseName>.<ext>`, or null if unset. */
  private fun syntheticLogoNameFor(fileName: String?, baseName: String): String? {
    if (StringUtils.isBlank(fileName)) {
      return null
    }
    if (fileName!!.endsWith(".png")) {
      return "$baseName.png"
    }
    return if (fileName.endsWith(".jpg") || fileName.endsWith(".jpeg")) {
      "$baseName.jpg"
    } else "$baseName.gif"
  }

  /** Resolves a configured logo file name to a [File]: used as is when absolute, else under `<resourceDir>/images`. */
  private fun resolveLogoFile(fileName: String?): File? {
    fileName?.let {
      if (it.isNotBlank()) {
        var file = File(it)
        if (!file.isAbsolute) {
          file = Paths.get(resourceDirName, "images", it).toFile()
        }
        return file
      }
    }
    return null
  }

  companion object {
    /**
     * Spring reads projectforge.properties as ISO-8859-1, but older installations got a UTF-8 file with a plain `€`
     * (shown as `â‚¬`). Reads such a text as UTF-8 again; any other text is returned unchanged.
     */
    @JvmStatic
    fun fixMojibake(text: String?): String? {
      if (text.isNullOrEmpty() || text.any { it.code > 0xFF }) return text
      val decoded = String(text.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
      return if (decoded.length < text.length && !decoded.contains('\uFFFD')) decoded else text
    }

    /** Upper bound of [vacationAutoBookingDays]: the first run of the job books a week back at most. */
    const val MAX_VACATION_AUTO_BOOKING_DAYS = 7L

    @Transient
    private val nonExistingResources: MutableSet<String> = HashSet()

    @Transient
    private val existingResources: MutableSet<String> = HashSet()

    /**
     * Available early in the spring start up phase. Usable by Flyway.
     */
    @JvmStatic
    var staticApplicationHomeDir: String? = null
      private set
    private val contractTypesTypeReference = object : TypeReference<List<ContractType>>() {}

    /**
     * The translated errors of the contract types of the configuration page: every type needs a value (unique,
     * it's stored in the contracts) and a label.
     */
    @JvmStatic
    internal fun validateContractTypes(types: List<ContractType>): List<String> {
      val errors = mutableListOf<String>()
      val values = mutableSetOf<String>()
      types.forEachIndexed { index, type ->
        val value = type.value?.trim()?.ifEmpty { null }
        val name = type.label?.trim()?.ifEmpty { null } ?: value ?: "${index + 1}"
        if (value == null) {
          errors.add(translateMsg("administration.configuration.contractTypes.error.value", name))
        } else if (!values.add(value)) {
          errors.add(translateMsg("administration.configuration.contractTypes.error.duplicate", value))
        }
        if (type.label.isNullOrBlank()) {
          errors.add(translateMsg("administration.configuration.contractTypes.error.label", name))
        }
      }
      return errors
    }

    private const val DEFAULT_RESOURCES_DIR = "resources"
    private val DEFAULT_FONTS_DIR = DEFAULT_RESOURCES_DIR + File.separator + "fonts"
    private fun showNonExistingMessage(file: File, directory: Boolean) {
      // Synchronized not needed, for concurrent calls, output entries exist twice in the worst case.
      if (!nonExistingResources.contains(file.absolutePath)) {
        nonExistingResources.add(file.absolutePath)
        existingResources.remove(file.absolutePath) // If changed by administrator during application running.
        val type = if (directory) "directory" else "file"
        log.info { "Using default " + type + " of ProjectForge, because " + type + "'" + file.absolutePath +
              "' does not exist (OK)" }
      }
    }

    private fun showExistingMessage(file: File, directory: Boolean) {
      // Synchronized not needed, for concurrent calls, output entries exist twice in the worst case.
      if (!existingResources.contains(file.absolutePath)) {
        existingResources.add(file.absolutePath)
        nonExistingResources.remove(file.absolutePath) // If changed by administrator during application running.
        val type = if (directory) "directory" else "file"
        log.info { "Using existing " + type + ":" + file.absolutePath }
      }
    }

    const val MIN_LOGO_HEIGHT = 12
    const val MAX_LOGO_HEIGHT = 48

    private const val CURRENCY_SYMBOL_KEY = "projectforge.currencySymbol"
    private const val CURRENCY_KEY = "projectforge.currency"
    private const val DEFAULT_LOCALE_KEY = "projectforge.defaultLocale"
    private const val DEFAULT_TIME_NOTATION_KEY = "projectforge.defaultTimeNotation"
    private const val DEFAULT_FIRST_DAY_OF_WEEK_KEY = "projectforge.defaultFirstDayOfWeek"
    private const val LOGO_FILE_KEY = "projectforge.logoFile"

    private const val LOGO_FILE_DARK_KEY = "projectforge.logoFileDark"

    private const val LOGO_HEIGHT_KEY = "projectforge.logoHeight"

    private const val FAVICON_FILE_KEY = "projectforge.faviconFile"

    private const val ENVIRONMENT_FILE = "environment.sh"
    private const val ENVIRONMENT_FILE_INITIAL_CONTENT = "#!/bin/bash\n\n" +
        "# Set the java options and arguments here for Your docker installation only.\n\n" +
        "# Increase ProjectForge's memory setting:\n" +
        "#export JAVA_OPTS=\"-DXmx4g\"\n" +
        "export JAVA_OPTS=\n\n" +
        "# For license file of Milton (CardDAV/CalDAV):\n" +
        "#export JAVA_OPTS=\"\$JAVA_OPTS -Dloader.path=\${HOME}/ProjectForge/resources/milton\"\n\n" +
        "# Define your optional program arguments here\n" +
        "export JAVA_ARGS=\n"
  }
}
