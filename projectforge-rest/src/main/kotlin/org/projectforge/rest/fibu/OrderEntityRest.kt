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

package org.projectforge.rest.fibu

import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.PageRoutes
import org.projectforge.SystemStatus
import org.projectforge.business.PfCaches
import org.projectforge.business.configuration.DomainService
import org.projectforge.business.fibu.*
import org.projectforge.business.fibu.contributionmargin.ContributionMarginBubbleGrouping
import org.projectforge.business.fibu.contributionmargin.ContributionMarginBubbles
import org.projectforge.business.fibu.contributionmargin.ContributionMarginBreakdown
import org.projectforge.business.fibu.contributionmargin.ContributionMarginData
import org.projectforge.business.fibu.contributionmargin.ContributionMarginDetails
import org.projectforge.business.fibu.contributionmargin.ContributionMarginLevel
import org.projectforge.business.fibu.contributionmargin.ContributionMarginResult
import org.projectforge.business.fibu.contributionmargin.ContributionMarginService
import org.projectforge.business.fibu.kost.KundeCache
import org.projectforge.business.user.ProjectForgeGroup
import org.projectforge.business.user.UserRightValue
import org.projectforge.common.i18n.UserException
import org.projectforge.framework.access.AccessChecker
import org.projectforge.framework.access.OperationType
import org.projectforge.framework.i18n.InternalErrorException
import org.projectforge.framework.i18n.translate
import org.projectforge.framework.i18n.translateMsg
import org.projectforge.framework.json.JsonUtils
import org.projectforge.framework.persistence.api.BaseSearchFilter
import org.projectforge.framework.persistence.api.MagicFilter
import org.projectforge.framework.persistence.api.MagicFilterEntry
import org.projectforge.framework.persistence.api.QueryFilter
import org.projectforge.framework.persistence.api.SortProperty
import org.projectforge.framework.persistence.api.SortPropertyComparator
import org.projectforge.framework.persistence.api.impl.CustomResultFilter
import org.projectforge.framework.persistence.user.api.ThreadLocalUserContext
import org.projectforge.framework.time.DateHelper
import org.projectforge.framework.time.PFDay
import org.projectforge.framework.time.PFDayUtils
import org.projectforge.model.rest.RestPaths
import org.projectforge.rest.fibu.dashboard.OrderDashboard
import org.projectforge.rest.fibu.dashboard.OrderDashboardService
import org.projectforge.rest.config.Rest
import org.projectforge.rest.config.RestUtils
import org.projectforge.rest.core.AbstractDTOEntityRest
import org.projectforge.rest.core.AccessChecked
import org.projectforge.rest.core.buildQueryFilter
import org.projectforge.rest.core.RestButtonEvent
import org.projectforge.rest.core.ResultSet
import org.projectforge.rest.core.ValidationUtils
import org.projectforge.rest.dto.Auftrag
import org.projectforge.rest.dto.PostData
import org.projectforge.ui.AutoCompletion
import org.projectforge.ui.ResponseAction
import org.projectforge.ui.UIColor
import org.projectforge.ui.UILabelledElement
import org.projectforge.ui.ValidationError
import org.projectforge.ui.filter.UIFilterElement
import org.projectforge.ui.filter.UIFilterListElement
import org.projectforge.ui.filter.UIFilterListValue
import org.projectforge.ui.filter.UIFilterObjectElement
import org.projectforge.ui.filter.inGroup
import org.projectforge.ui.filter.addLeading
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import jakarta.annotation.PostConstruct
import jakarta.servlet.http.HttpServletRequest
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Date

private val log = KotlinLogging.logger {}

@RestController
@RequestMapping("${Rest.URL}/order")
open class OrderEntityRest : // open: proxied by Spring.
  AbstractDTOEntityRest<AuftragDO, Auftrag, AuftragDao>(
    AuftragDao::class.java,
    "fibu.auftrag.title",
    // The clone is offered for editing and saved by the user (as the recurring invoice is,
    // OutgoingInvoiceEntityRest), not saved right away — hence CLONE, not AUTOSAVE. See prepareClone.
    cloneSupport = CloneSupport.CLONE,
  ) {

  @Autowired
  private lateinit var orderAccessChecker: AccessChecker

  @Autowired
  private lateinit var domainService: DomainService

  @Autowired
  private lateinit var forecastOrderAnalysis: ForecastOrderAnalysis

  @Autowired
  private lateinit var orderDashboardService: OrderDashboardService

  @Autowired
  private lateinit var orderExport: OrderExport

  @Autowired
  private lateinit var forecastExport: ForecastExport

  @Autowired
  private lateinit var forecastPeriodSums: ForecastPeriodSums

  @Autowired
  private lateinit var orderSnapshotList: OrderSnapshotList

  @Autowired
  private lateinit var orderStatisticsCache: OrderStatisticsCache

  @Autowired
  private lateinit var rechnungDao: RechnungDao

  /**
   * Resolved on use: the invoice rest is no dependency of the order rest beyond the flag invoiceInsertAccess.
   * ObjectProvider, not @Lazy: @Lazy injects a CGLIB proxy, which logs a warning for every final method at startup
   * and would run those methods on the proxy with uninitialized fields.
   */
  @Autowired
  private lateinit var outgoingInvoiceEntityRestProvider: ObjectProvider<OutgoingInvoiceEntityRest>

  @Autowired
  private lateinit var kontoCache: KontoCache

  @Autowired
  private lateinit var kundeCache: KundeCache

  @Autowired
  private lateinit var auftragsCache: AuftragsCache

  @Autowired
  private lateinit var auftragsRechnungCache: AuftragsRechnungCache

  @Autowired
  private lateinit var rechnungCache: RechnungCache

  @Autowired
  private lateinit var contributionMarginService: ContributionMarginService

  @Autowired
  private lateinit var statisticsFilterService: OrderStatisticsFilterService

  /**
   * Warning of a notification mail that could not be sent, handed from [onAfterSaveOrUpdate] to
   * [onAfterEdit] within one request. A thread local because this rest service is a singleton serving
   * every user, so a field would leak one user's message into another user's response.
   */
  private val notificationFailure = ThreadLocal<String?>()

  /**
   * Builds a fresh [AuftragDO] instead of mutating the persisted one on purpose: the persistence layer
   * merges the posted object over the database row (`BaseDOPersistenceService.privateUpdate` ->
   * `CandHMaster.copyValues`) and `AuftragRight.hasAccess(obj, oldObj)` compares the posted object
   * against the persisted one — mutating the latter would compare it against itself and defeat the
   * `vollstaendigFakturiert` protection.
   *
   * Because of that merge, every field the DTO doesn't carry ends up as null in the database. The
   * attachment fields are such fields (they are written by the attachment endpoints, not by this form),
   * so they are copied back from the database row, exactly as `AuftragEditPage.update` does. So is
   * `uiStatusAsXml`, which belongs to the Wicket form alone.
   */
  override fun transformForDB(dto: Auftrag): AuftragDO {
    val auftragDO = AuftragDO()
    dto.copyTo(auftragDO)
    if (auftragDO.kunde != null) {
      // A customer chosen from the list wins over the free text one, see AuftragEditPage.onSaveOrUpdate.
      auftragDO.kundeText = null
    }
    if (auftragDO.nummer == null) {
      auftragDO.nummer = baseDao.getNextNumber(auftragDO)
    }
    assignNumbersToNewRows(auftragDO)
    dto.id?.let { id ->
      baseDao.find(id, checkAccess = false)?.let { dbObj ->
        auftragDO.attachmentsCounter = dbObj.attachmentsCounter
        auftragDO.attachmentsNames = dbObj.attachmentsNames
        auftragDO.attachmentsIds = dbObj.attachmentsIds
        auftragDO.attachmentsSize = dbObj.attachmentsSize
        auftragDO.attachmentsLastUserAction = dbObj.attachmentsLastUserAction
        // Which position rows the Wicket form shows collapsed (`AuftragDao.onInsertOrModify` writes it on
        // every save). Another field the DTO doesn't carry, and this form has no use for: the collapsed
        // state of a row is the user's, not the order's, so projectforge-next keeps it in the browser
        // instead. Copied back so a save from here doesn't clear what Wicket remembered.
        auftragDO.uiStatusAsXml = dbObj.uiStatusAsXml
      }
    }
    return auftragDO
  }

  override fun transformFromDB(obj: AuftragDO, editMode: Boolean): Auftrag {
    val auftrag = Auftrag()
    // Only the edit page needs the positions and the payment schedules, and only it can afford them:
    // both are lazy, so mapping them is a query per order (see Auftrag.copyFrom).
    if (editMode) {
      auftrag.copyFromWithCollections(obj)
    } else {
      auftrag.copyFrom(obj)
    }
    // writeAccess/deleteAccess are filled generically by AbstractEntityRest.getById, see
    // EntityAccessSupport. Only the per-field right below is specific to an order.
    // Changeable only for the accounting staff with the invoice right, which is what
    // AuftragRight.hasAccess enforces on write. Wicket offers the checkbox to a non-finance user anyway
    // and lets the save fail with `fibu.auftrag.error.vollstaendigFakturiertProtection`; the next form
    // disables it instead, so it never offers a change the DAO would refuse — and shows it to everybody
    // else read-only rather than hiding the information, as Wicket does. The DAO stays the authority.
    auftrag.vollstaendigFakturiertWriteAccess = orderAccessChecker.hasLoggedInUserRight(
      RechnungDao.USER_RIGHT_ID, false, UserRightValue.READWRITE
    ) && orderAccessChecker.isLoggedInUserMemberOfGroup(ProjectForgeGroup.FINANCE_GROUP)
    // Whether the invoice numbers of the positions may link to the invoice's own page: the select access
    // on outgoing invoices, exactly as Wicket's InvoicePositionsPanel gates its link. A non-finance user
    // who may read this order still sees the numbers, but as plain text (see Auftrag.invoicesSelectAccess).
    auftrag.invoicesSelectAccess = rechnungDao.hasLoggedInUserSelectAccess(throwException = false)
    // Whether the order form offers "create invoice" (whole order and per position): the insert right of invoices and
    // the access to a single invoice, see OutgoingInvoiceEntityRest.newBaseDTO, which checks both again.
    auftrag.invoiceInsertAccess = editMode && outgoingInvoiceEntityRestProvider.getObject().hasInvoiceInsertAccess()
    if (obj.id == null) {
      return auftrag
    }
    if (auftrag.erfassungsDatum == null) {
      // Old orders may have no date of entry, see AuftragEditPage.onPreEdit.
      auftrag.erfassungsDatum = obj.created?.let { PFDay.from(it).localDate }
        ?: auftrag.angebotsDatum
            ?: LocalDate.now()
    }
    // Preselected as soon as anybody but the logged-in user would be notified: the contact persons and
    // everybody who has edited the order before (AuftragDao.getNotificationRecipients).
    auftrag.sendEMailNotification = runCatching { baseDao.getNotificationRecipients(obj).isNotEmpty() }
      .getOrElse { ex ->
        log.warn(ex) { "Can't determine the notification recipients of order #${obj.nummer}: ${ex.message}" }
        false
      }
    return auftrag
  }

  /**
   * Presets the status, the date of entry, the date of offer and the contact person of a new order, as
   * `AuftragEditPage.onPreEdit` does. The date of decision stays empty: it is only known once the
   * customer has decided.
   */
  override fun newBaseDTO(request: HttpServletRequest?): Auftrag {
    val auftrag = super.newBaseDTO(request)
    val today = LocalDate.now()
    // `AuftragDO.status` has no default, and `AuftragDao.onInsertOrModify` refuses null (as well as
    // OPTIONAL). Wicket gets away without a preset because its drop down cannot be empty
    // (`setNullValid(false)`, AuftragEditForm), which silently makes the first constant the answer —
    // so that constant is named here instead, for both frontends.
    auftrag.status = AuftragsStatus.IN_ERSTELLUNG
    auftrag.angebotsDatum = today
    auftrag.erfassungsDatum = today
    if (orderAccessChecker.isLoggedInUserMemberOfGroup(ProjectForgeGroup.PROJECT_MANAGER)) {
      // The project manager is the contact person of their own order, so there is nobody to notify.
      auftrag.contactPerson = ThreadLocalUserContext.loggedInUser?.let { org.projectforge.rest.dto.User(it) }
      auftrag.sendEMailNotification = false
    }
    return auftrag
  }

  /**
   * A new order built from this one, as the recurring invoice is built by `OutgoingInvoiceEntityRest`.
   *
   * @see prepareOrderClone for what a clone keeps and what it drops.
   */
  override fun prepareClone(dto: Auftrag): Auftrag {
    return prepareOrderClone(super.prepareClone(dto), LocalDate.now())
  }

  /**
   * Sends the notification mail to the contact persons and previous editors of the order, if the form asked for it
   * (see AuftragDao.sendNotificationIfRequired).
   *
   * Deliberate deviation from Wicket, which notifies on an update only for
   * `EntityCopyStatus.MAJOR`: that status doesn't reach this hook, so every save notifies here. The
   * checkbox is unchecked by default whenever there is nobody to notify but the logged-in user, so this
   * affects the case of an explicit request only.
   *
   * A failing notification must never fail the save: this hook runs after the order has been committed
   * (`EntityRestUtils.saveOrUpdate`), so an exception escaping here would answer a written order
   * with HTTP 406 and the client would show an error for a change that did happen. It must not stay
   * silent either — the user asked for the mail, and a save reported as successful while the mail was
   * never sent is the worst of the two. Hence it is remembered here and attached to the response as a
   * warning by [onAfterEdit], which is what the client toasts.
   */
  override fun onAfterSaveOrUpdate(request: HttpServletRequest, obj: AuftragDO, postData: PostData<Auftrag>) {
    super.onAfterSaveOrUpdate(request, obj, postData)
    if (!postData.data.sendEMailNotification) {
      return
    }
    val operationType = if (postData.data.id == null) OperationType.INSERT else OperationType.UPDATE
    val url = domainService.getDomain(
      PageRoutes.standardEditPage(category).replace(PageRoutes.ID_PLACEHOLDER, "${obj.id}")
    )
    try {
      baseDao.sendNotificationIfRequired(obj, operationType, url)
    } catch (ex: Exception) {
      log.error(ex) { "Order #${obj.nummer} (id=${obj.id}) was saved, but sending the notification mail failed: ${ex.message}" }
      // The reason as the user can read it. Both exception types of SendMail.send carry an i18n key
      // (`mail.error.missingToAddress`, `mail.error.exception`) — and put that key in their `message`, so
      // without translating it the user would read the key itself. Anything else has nothing translatable
      // to say, and its message is the best there is.
      val reason = when (ex) {
        is UserException -> translateMsg(ex)
        is InternalErrorException -> translateMsg(ex.i18nKey, *(ex.params ?: emptyArray()))
        else -> ex.message
      }
      notificationFailure.set(translateMsg("fibu.auftrag.notification.error", reason ?: ""))
    }
  }

  /**
   * The response of a save, carrying the warning of a notification that could not be sent.
   *
   * Here rather than in [onAfterSaveOrUpdate], because that hook has no response to write to yet: the
   * action is built afterwards, by the [onAfterSave]/[onAfterUpdate] this method backs (see
   * `EntityRestUtils.saveOrUpdate`). The two run in the same request on the same thread, which is
   * what the thread local hands the message over by — and why it is cleared here, so a message left
   * behind by an earlier request of the same worker thread can't surface on an unrelated save.
   */
  override fun onAfterEdit(
    request: HttpServletRequest,
    obj: AuftragDO,
    postData: PostData<Auftrag>,
    event: RestButtonEvent
  ): ResponseAction {
    val responseAction = super.onAfterEdit(request, obj, postData, event)
    val message = notificationFailure.get()
    // Unconditionally, so nothing is left behind for the next request on this thread.
    notificationFailure.remove()
    message?.let {
      responseAction.message = ResponseAction.Message(message = it, color = UIColor.WARNING)
    }
    return responseAction
  }

  /**
   * The rules the period of performance adds on top of the field rules, which are validated generically
   * for the order and its nested rows alike ([ValidationUtils.validateFields]).
   *
   * These cannot be expressed as field annotations: they compare two dates, and two of them make a field
   * mandatory only depending on another row's `periodOfPerformanceType`.
   */
  override fun validate(validationErrors: MutableList<ValidationError>, dto: Auftrag) {
    super.validate(validationErrors, dto)
    PeriodOfPerformanceValidator.validate(
      periodOfPerformanceBegin = dto.periodOfPerformanceBegin,
      periodOfPerformanceEnd = dto.periodOfPerformanceEnd,
      positions = dto.positionen?.filter { !it.deleted }?.map { position ->
        PeriodOfPerformanceValidator.Position(
          type = position.periodOfPerformanceType,
          begin = position.periodOfPerformanceBegin,
          end = position.periodOfPerformanceEnd,
        )
      },
      instalments = dto.paymentSchedules?.map {
        PeriodOfPerformanceValidator.Instalment(
          begin = it.periodOfPerformanceBegin,
          end = it.periodOfPerformanceEnd,
          deleted = it.deleted,
        )
      },
    ).forEach { error ->
      val message = error.labelKey?.let { translateMsg(error.messageKey, translate(it)) } ?: translate(error.messageKey)
      validationErrors.add(ValidationError(message, fieldId = error.fieldId, messageId = error.messageKey))
    }
  }

  @PostConstruct
  private fun postConstruct() {
    /**
     * Enable attachments for this entity.
     */
    enableAttachments()
  }

  /**
   * Adds the statistics of the whole result set, the ones the Wicket list shows above its table
   * (`AuftragListForm.addStatistics`).
   *
   * Computed here rather than in the browser: two of the six sums — the acquisition sum and the not yet
   * invoiced sum — are no property of the [Auftrag] DTO at all, and which statuses count as commissioned
   * and how a probability of occurrence weighs into the acquisition sum is [OrderInfo]'s business. A
   * second implementation on the client would be a second answer. It costs nothing beyond the rows that
   * were loaded anyway: [AuftragsStatistik.add] is a map lookup in [AuftragsCache] per order.
   *
   * Sent as data, not as the markdown [ResultSet.resultInfo] carries for the legacy React app: the hand
   * built next page formats currency in the user's locale and takes its colours from css tokens (see
   * OrderStatisticsLine there).
   */
  override fun postProcessResultSet(
    resultSet: ResultSet<AuftragDO>,
    request: HttpServletRequest,
    magicFilter: MagicFilter,
  ): ResultSet<*> {
    val result = super.postProcessResultSet(resultSet, request, magicFilter)
    val forecastPeriod = forecastPeriod(magicFilter)
    // The amounts the forecast expects in the asked period per order, next to the order's sums (same numbers as the
    // export). Calculated once for the rows and, in the non-paged list, for the statistics.
    val forecastSums = forecastPeriod?.let { period ->
      resultSet.resultSet.mapNotNull { order ->
        val info = infoOf(order) ?: return@mapNotNull null
        order.id!! to forecastPeriodSums.sumInPeriod(info, period.first, period.second)
      }.toMap()
    }
    forecastSums?.let { sums ->
      result.resultSet.filterIsInstance<Auftrag>()?.forEach { row -> row.forecastSumInPeriod = sums[row.id] }
    }
    if (resultSet.offset == null) {
      // Non-paged POST list: the result set is the whole result, so its statistics are the whole result's.
      result.statistics = OrderStatistics(
        baseDao.buildStatistik(resultSet.resultSet),
        forecastSums?.values?.fold(BigDecimal.ZERO, BigDecimal::add),
        resolvedSnapshotDate(magicFilter),
        snapshotDate(magicFilter),
      )
    }
    snapshotWarning(magicFilter)?.let { result.resultWarning = it }
    // Server-side paged: resultSet.resultSet is one page; the whole-result statistics were computed over the
    // full id list in aggregate() and carried through the DTO transform, so they are left as they are here.
    return result
  }

  /**
   * Opts the order list into the lean row: [Auftrag.copyFrom4ListRow] fills only the columns of
   * `order.page.tsx`, which is what the hand built next page renders.
   *
   * On a large order book (several thousand rows) a row shrinks to less than half its size, both
   * uncompressed and on the wire. Most of it is the four manager DTOs (~524 B/row
   * for a column showing nothing but the derived `assignedPersons` string), the sums travelling twice (raw
   * and pre-formatted), and a dozen fields no column reads.
   */
  override fun newDTO(): Auftrag {
    return Auftrag()
  }

  /**
   * The sums and counters of a list of orders, each counter being the number of orders that contributed
   * to the sum beside it — a sum of 0.00 over 0 orders is a line the client leaves out, exactly as the
   * Wicket page hides it.
   */
  class OrderStatistics(
    statistics: AuftragsStatistik,
    val forecastSumInPeriod: BigDecimal? = null,
    /** The day of the snapshot the list shows (Stichtag filter), null for the current order book. */
    val snapshotDate: LocalDate? = null,
    /** The Stichtag asked for; differs from [snapshotDate] if that day has no snapshot of its own. */
    val requestedSnapshotDate: LocalDate? = null,
  ) {
    val netSum: BigDecimal = statistics.nettoSum
    val counter: Int = statistics.counter
    val akquiseSum: BigDecimal = statistics.akquiseSum
    val counterAkquise: Int = statistics.counterAkquise
    val commissionedSum: BigDecimal = statistics.beauftragtSum
    val counterCommissioned: Int = statistics.counterBeauftragt
    val invoicedSum: BigDecimal = statistics.invoicedSum
    val counterInvoiced: Int = statistics.counterInvoiced
    val notYetInvoicedSum: BigDecimal = statistics.notYetInvoicedSum
    val counterNotYetInvoiced: Int = statistics.counterNotYetInvoiced
    val toBeInvoicedSum: BigDecimal = statistics.toBeInvoiced
    val counterToBeInvoiced: Int = statistics.counterToBeInvoiced
  }

  override fun addMagicFilterElements(elements: MutableList<UILabelledElement>) {
    // The group the position filters belong to, hand-set: the three below are not derived from a property,
    // and the ones that are get "Pos." from AuftragDO.positionen (label.position.short), which is the
    // abbreviation of a table column, not a heading.
    val positions = translate("fibu.auftrag.positions")
    elements.filterIsInstance<UIFilterElement>()
      .filter { it.id.startsWith("positionen.") }
      .forEach { it.group = positions }
    elements.add(
      UIFilterListElement("positionsArt", label = translate("fibu.auftrag.position.art"))
        .buildValues(AuftragsPositionsArt::class.java)
        .inGroup(positions, translate("fibu.auftrag.position.art"))
    )
    elements.add(
      UIFilterListElement("positionsStatus", label = translate("fibu.auftrag.positions"), defaultFilter = true)
        .buildValues(AuftragsStatus::class.java)
        .inGroup(positions, translate("status"))
    )
    elements.add(
      UIFilterListElement("positionsPaymentType", label = translate("fibu.auftrag.position.paymenttype"))
        .buildValues(AuftragsPositionsPaymentType::class.java)
        .inGroup(positions, translate("fibu.auftrag.position.paymenttype"))
    )
    elements.add(
      UIFilterListElement("fakturiert", label = translate("fibu.auftrag.status.fakturiert"), defaultFilter = true)
        .buildValues(AuftragFakturiertFilterStatus::class.java)
    )
    // When the next invoice is due: the date of the earliest reached payment schedule, or today if something is
    // to be invoiced immediately. Consumed in preProcessMagicFilter.
    elements.add(
      UIFilterElement(
        NEXT_INVOICE_DATE_FILTER,
        UIFilterElement.FilterType.DATE,
        label = translate("fibu.auftrag.nextInvoice"),
      )
    )
    // The months the forecast expects an invoice in, see ForecastPeriodSums. Consumed in preProcessMagicFilter.
    elements.add(
      UIFilterElement(
        FORECAST_PERIOD_FILTER,
        UIFilterElement.FilterType.DATE,
        label = translate("fibu.auftrag.forecastPeriod"),
      )
    )
    // The order book as it was on a past day, read from the daily snapshots (see OrderSnapshotList). Consumed in
    // alternativeList; the list says clearly that it shows a historical state.
    elements.add(
      UIFilterElement(
        SNAPSHOT_DATE_FILTER,
        UIFilterElement.FilterType.DAY,
        label = translate("fibu.auftrag.snapshotDate"),
      )
    )
    val statusFilter = elements.find { it is UIFilterElement && it.id == "status" } as UIFilterElement
    statusFilter.defaultFilter = true
    // The two ends of the period of performance are one question, as the edit form asks it: one label,
    // two dates. `searchFields` yields them as two independent date range filters ("Leistungszeitraum
    // von" with its own from/to, the same for "bis"), which are four dates for what a user reads as a
    // single time window — and each of them alone matches orders whose *other* end lies outside it.
    elements.removeIf { it is UIFilterElement && it.id in PERIOD_OF_PERFORMANCE_FIELDS }
    elements.add(
      UIFilterElement(
        PERIOD_OF_PERFORMANCE_FILTER,
        UIFilterElement.FilterType.DATE,
        label = translate("fibu.periodOfPerformance"),
      )
    )
    // The customer as the list's cell shows it, entity or free text, picked from the customers the order book
    // names (CustomerChecklistFilter). Replaces the free-text pills on the customer's name and on the free-text
    // customer, which ask the same question by a name fragment. The project likewise (ProjectChecklistFilter),
    // replacing the pills on every field of the embedded project, its customer's included.
    elements.removeTextFilters("kunde", "kundeText", "projekt")
    elements.addLeading(businessUnitFilter.element(), customerFilter.element(), projectFilter.element())
    // The contact person is an @IndexedEmbedded PFUserDO reference, so `searchFields` expands it into
    // free-text pills on the user's name parts (username/firstname/lastname). Replace those with a user
    // picker, as the edit form offers — a person is searched by picking them, not by typing a name
    // fragment. The additional contacts (a csv of ids, no pills) get a picker of their own. Both are
    // consumed by the picked user's id in preProcessMagicFilter.
    USER_FILTER_FIELDS.forEach { (property, i18nKey) ->
      elements.removeIf { it is UIFilterElement && it.id.startsWith("$property.") }
      elements.add(
        UIFilterObjectElement(
          property,
          label = translate(i18nKey),
          autoCompletion = AutoCompletion.getAutoCompletion4Users(),
        )
      )
    }
  }

  override fun preProcessMagicFilter(target: QueryFilter, source: MagicFilter): List<CustomResultFilter<AuftragDO>>? {
    val filters = mutableListOf<CustomResultFilter<AuftragDO>>()

    val positionTypeFilter = source.entries.find { it.field == "positionsArt" }
    positionTypeFilter?.synthetic = true // Don't process this filter by data base.
    positionTypeFilter?.value?.values?.let {
      if (it.isNotEmpty()) {
        filters.add(AuftragsPositionsArtFilter.create(it))
      }
    }

    val positionsStatusFilter = source.entries.find { it.field == "positionsStatus" }
    positionsStatusFilter?.synthetic = true // Don't process this filter by data base.
    positionsStatusFilter?.value?.values?.let {
      if (it.isNotEmpty()) {
        filters.add(AuftragsPositionsStatusFilter.create(it))
      }
    }

    val paymentTypeFilter = source.entries.find { it.field == "positionsPaymentType" }
    paymentTypeFilter?.synthetic = true // Don't process this filter by data base.
    paymentTypeFilter?.value?.values?.let {
      if (it.isNotEmpty()) {
        filters.add(AuftragsPositionsPaymentTypeFilter.create(it))
      }
    }

    val fakturiertFilter = source.entries.find { it.field == "fakturiert" }
    fakturiertFilter?.synthetic = true // Don't process this filter by data base.
    fakturiertFilter?.value?.values?.let {
      if (it.isNotEmpty()) {
        filters.add(AuftragFakturiertFilter.create(it))
      }
    }
    // The person pickers (see addMagicFilterElements) send the chosen user as `value.id`. The contact
    // person becomes an equality on the reference's id; the additional contacts, comma separated ids, the
    // orders the cache knows the user as additional contact of. Synthetic, so the generic processor doesn't
    // also try to match the bare property name.
    USER_FILTER_FIELDS.forEach { (property, _) ->
      source.entries.find { it.field == property }?.let { entry ->
        entry.synthetic = true
        val userId = entry.value.id ?: entry.value.value?.toLongOrNull()
        if (userId != null) {
          if (property == ADDITIONAL_CONTACTS_FILTER) {
            val orderIds = AuftragsCache.instance.getOrderIdsWithAdditionalContact(userId)
            // No order: an id no order has, for an empty IN clause isn't valid SQL.
            target.add(if (orderIds.isEmpty()) QueryFilter.eq("id", -1L) else QueryFilter.isIn("id", orderIds))
          } else {
            target.add(QueryFilter.eq("$property.id", userId))
          }
        }
      }
    }
    // Pickers of the former manager fields, still in filters the users saved before. The fields are no
    // longer maintained, so they are ignored.
    LEGACY_USER_FILTER_FIELDS.forEach { property ->
      source.entries.find { it.field == property }?.synthetic = true
    }
    source.entries.find { it.field == NEXT_INVOICE_DATE_FILTER }?.let { entry ->
      entry.synthetic = true // No property of AuftragDO, but calculated by OrderInfo.
      val from = PFDayUtils.parseDate(entry.value.fromValue)
      val until = PFDayUtils.parseDate(entry.value.toValue)
      if (from != null || until != null) {
        filters.add(AuftragNextInvoiceDateFilter(from, until))
      }
    }
    source.entries.find { it.field == SNAPSHOT_DATE_FILTER }?.synthetic = true // Read by alternativeList.
    source.entries.find { it.field == FORECAST_PERIOD_FILTER }?.let { entry ->
      entry.synthetic = true // No property of AuftragDO, but calculated by the forecast.
      forecastPeriod(source)?.let { filters.add(AuftragForecastPeriodFilter(it.first, it.second, forecastPeriodSums)) }
    }
    addPeriodOfPerformanceCriterion(target, source)
    customerFilter.addCriterion(target, source)
    businessUnitFilter.addCriterion(target, source)
    projectFilter.addCriterion(target, source)
    return filters
  }

  /**
   * The day of the [SNAPSHOT_DATE_FILTER] entry, null if the list shows the current order book. Not yet the day of the
   * snapshot used, which is the newest one on or before it (see [OrderSnapshotList.resolveDay]).
   *
   * One day ([UIFilterElement.FilterType.DAY], `value.value`). The bounds are read only as a fallback, for a filter
   * stored while the field was a date range: the end counts then.
   */
  private fun snapshotDate(filter: MagicFilter): LocalDate? {
    val entry = filter.entries.find { it.field == SNAPSHOT_DATE_FILTER } ?: return null
    return PFDayUtils.parseDate(entry.value.value?.trim())
      ?: PFDayUtils.parseDate(entry.value.toValue)
      ?: PFDayUtils.parseDate(entry.value.fromValue)
  }

  /** The day of the snapshot the list of [filter] shows, null for the current order book. */
  private fun resolvedSnapshotDate(filter: MagicFilter): LocalDate? =
    snapshotDate(filter)?.let { orderSnapshotList.resolveDay(it) }

  override fun hasAlternativeList(filter: MagicFilter): Boolean = snapshotDate(filter) != null

  /**
   * With the Stichtag, the day of the snapshot belongs to the key of the cached id list: the newest snapshot on or
   * before a day changes once the snapshot of that day is stored, and a page must come from the snapshot its id list
   * and statistics were built from.
   */
  override fun listFingerprint(filter: MagicFilter): String {
    val day = resolvedSnapshotDate(filter) ?: return super.listFingerprint(filter)
    return "${super.listFingerprint(filter)}@$day"
  }

  /** The info of an order: the one of its snapshot, if it was restored from one, otherwise the current one. */
  private fun infoOf(order: AuftragDO): OrderInfo? =
    if (order.info.snapshotDate != null) order.info else auftragsCache.getOrderInfo(order.id)

  /**
   * The Stichtag filter: the orders of the order book snapshot, filtered and sorted in memory, see
   * [OrderSnapshotList]. The snapshot is no database table, so nothing of the normal list's query applies.
   */
  override fun alternativeList(filter: MagicFilter): List<AuftragDO>? {
    val requested = snapshotDate(filter) ?: return null
    val day = orderSnapshotList.resolveDay(requested)
    // What the snapshot can't answer is left out, as the list says (see snapshotWarning), rather than being applied
    // with today's data (e.g. the additional contacts).
    val snapshotFilter = filter.clone().also { clone ->
      val unsupported = OrderSnapshotList.unsupportedFields(clone.entries.map { it.field }).toSet()
      clone.entries.removeIf { it.field in unsupported }
    }
    val (queryFilter, customResultFilters) = buildQueryFilter(this, baseDao, snapshotFilter)
    val orders = orderSnapshotList.match(day, queryFilter, customResultFilters)
    // The computed columns read the state of the snapshot, the others the order's own properties.
    val sortProperties = filter.sortProperties.filter { it.property != computedSortTieBreak.property } +
        computedSortTieBreak
    return SortPropertyComparator.sort(orders, sortProperties, COMPUTED_SORT_PROPERTIES.keys) { order, property ->
      COMPUTED_SORT_PROPERTIES[property]?.invoke(order.info)
    }
  }

  /** The rows of a page of the snapshot list; the access is the current one, as in [OrderSnapshotList]. */
  override fun getListByIds(entityIds: Collection<Serializable>?, filter: MagicFilter): List<AuftragDO> {
    val requested = snapshotDate(filter) ?: return super.getListByIds(entityIds, filter)
    val day = orderSnapshotList.resolveDay(requested)
    val allowed = baseDao.select(entityIds)?.mapNotNull { it.id }?.toSet() ?: return emptyList()
    return orderSnapshotList.orders(day).filter { it.id in allowed }
  }

  /** What the list tells about the snapshot: criteria it can't apply are ignored, which must not go unnoticed. */
  private fun snapshotWarning(filter: MagicFilter): String? {
    snapshotDate(filter) ?: return null
    val ignored = OrderSnapshotList.unsupportedFields(
      filter.entries.filter { it.isCriterion }.map { it.field },
    )
    if (ignored.isEmpty()) {
      return null
    }
    return translate("fibu.auftrag.snapshotIgnoredFilters") + " " + ignored.joinToString(", ")
  }

  /**
   * One order as it was on the Stichtag: what the snapshot holds, read only. The answer of the page that opens from the
   * snapshot list; it is never the order to edit, see [OrderSnapshotView.snapshotDate].
   *
   * @param date The Stichtag of the list; the snapshot used is the newest one on or before it.
   */
  @AccessChecked("DAO: AuftragDao.select(ids) (select access of the order), read only")
  @GetMapping("snapshot/{date}/{id}")
  fun snapshotView(@PathVariable("date") date: String, @PathVariable("id") id: Long): ResponseEntity<OrderSnapshotView> {
    val requested = PFDayUtils.parseDate(date) ?: return ResponseEntity.badRequest().build()
    val day = orderSnapshotList.resolveDay(requested)
    // The access check of the current order book, as for the rows of the list.
    if (baseDao.select(listOf(id)).isNullOrEmpty()) {
      return ResponseEntity.notFound().build()
    }
    val order = orderSnapshotList.orders(day).find { it.id == id } ?: return ResponseEntity.notFound().build()
    return ResponseEntity.ok(OrderSnapshotView.from(order, requested, day, forecastPeriodSums))
  }

  /**
   * The period of the [FORECAST_PERIOD_FILTER] entry (first and last day, both inclusive). If only one end is
   * given, the period is the month of that one; null without the entry or without any date.
   */
  private fun forecastPeriod(filter: MagicFilter): Pair<LocalDate, LocalDate>? {
    val entry = filter.entries.find { it.field == FORECAST_PERIOD_FILTER } ?: return null
    val from = PFDayUtils.parseDate(entry.value.fromValue)
    val until = PFDayUtils.parseDate(entry.value.toValue)
    val first = from ?: until ?: return null
    val last = until ?: from ?: return null
    // An upside-down period asks for the same months, rather than for nothing.
    return if (first <= last) Pair(first, last) else Pair(last, first)
  }

  /**
   * Turns the single [PERIOD_OF_PERFORMANCE_FILTER] entry into the overlap criterion Wicket's
   * "Leistungszeitraum" fieldset uses (see [AuftragAndRechnungDaoHelper]): an order matches if its own
   * period reaches into the window asked for — end not before the window's start, begin not after its
   * end. Filtering `periodOfPerformanceBegin` by the window instead would hide a two-year order from a
   * one-month window it runs right through.
   *
   * Synthetic, because the entry's field is no property of [AuftragDO]: the predicate is over two of
   * them, so [MagicFilterProcessor] cannot derive it.
   */
  private fun addPeriodOfPerformanceCriterion(target: QueryFilter, source: MagicFilter) {
    val entry = source.entries.find { it.field == PERIOD_OF_PERFORMANCE_FILTER } ?: return
    entry.synthetic = true
    val filter = object : SearchFilterWithPeriodOfPerformance {
      override val periodOfPerformanceStartDate = PFDayUtils.parseDate(entry.value.fromValue)
      override val periodOfPerformanceEndDate = PFDayUtils.parseDate(entry.value.toValue)
    }
    AuftragAndRechnungDaoHelper.createCriterionForPeriodOfPerformance(filter).ifPresent { target.add(it) }
  }

  /**
   * The eight columns no `ORDER BY` can express, the way the Wicket list page has always sorted them
   * (`MyListPageSortableDataProvider` with `MyBeanComparator`). The four sums and the person days are
   * `@get:Transient` getters of [AuftragDO] over [OrderInfo], and the position count is a string ("#3");
   * all six are readable for free, because [AuftragsCache] answered them for every row loaded anyway — a
   * map lookup per comparison, not a query. The count sorts numerically, so `#2` comes before `#10`.
   *
   * The customer and the project sort by the very string the cell shows — `displayName`, formatted by
   * `KostFormatter` out of number and name ("473 - Air Liquide", "5.100.06: Xmlgate"), which is what the
   * Wicket list sorts by too. Ordering by `kunde.name`/`projekt.name` instead produced a list that looks
   * unsorted: the numbers lead every cell, so the names they hide sort in no visible order. The numbers
   * are left padded, so ordering by the string is ordering by the number.
   *
   * Wrapped over [AuftragDO] for [filterList] (the base contract); [computedSortValueById] reads the same
   * [COMPUTED_SORT_PROPERTIES] straight from [AuftragsCache] for the cheap id path of `sortIds`.
   */
  override val computedSortProperties: Map<String, (AuftragDO) -> Comparable<*>?>
    get() = COMPUTED_SORT_PROPERTIES.mapValues { (_, valueOf) ->
      // A snapshot order sorts by its own state (scripts sort the Stichtag list with filterList), see infoOf.
      { order: AuftragDO -> infoOf(order)?.let(valueOf) }
    }

  override val computedSortTieBreak get() = SortProperty.desc(AuftragDO::nummer.name)

  /** The order book has thousands of rows, so `sortIds` reads its keys from the cache rather than load them. */
  override val hasComputedSortById get() = true

  /**
   * The `nummer` tie-break resolves against [OrderInfo.nummer] here (an id has no reflective `nummer`);
   * [filterList] resolves it against `AuftragDO.nummer` — the same value, so both paths order equal
   * computed values identically. An id whose info is not (yet) cached sorts as blank.
   */
  override fun computedSortValueById(id: Long, property: String): Comparable<*>? {
    val info = auftragsCache.getOrderInfo(id) ?: return null
    return COMPUTED_SORT_PROPERTIES[property]?.invoke(info)
      ?: if (property == AuftragDO::nummer.name) info.nummer else null
  }

  /**
   * The whole-result statistics of a server-side paged order list: computed over the full id list, not over
   * the single page [postProcessResultSet] sees, so the footer shows the sums of every matching order (see
   * `dev-docs/next/list-paging.md`). Each id's [OrderInfo] is a cache lookup, so this stays cheap for the whole
   * result. The non-paged `POST list` keeps computing the same statistics over its (complete) result set in
   * [postProcessResultSet].
   */
  override fun aggregate(ids: LongArray, filter: MagicFilter): Any? {
    val statistics = AuftragsStatistik()
    val forecastPeriod = forecastPeriod(filter)
    // The state of the snapshot, if the list shows one: the cache knows the current one only.
    val snapshotDay = resolvedSnapshotDate(filter)
    val snapshotOrders = snapshotDay?.let { day -> orderSnapshotList.orders(day).associateBy { it.id } }
    var forecastSum: BigDecimal? = forecastPeriod?.let { BigDecimal.ZERO }
    ids.forEach { id ->
      val info = if (snapshotOrders != null) snapshotOrders[id]?.info else auftragsCache.getOrderInfo(id)
      info?.let {
        statistics.add(it)
        if (forecastPeriod != null) {
          forecastSum = forecastSum!! + forecastPeriodSums.sumInPeriod(it, forecastPeriod.first, forecastPeriod.second)
        }
      }
    }
    return OrderStatistics(statistics, forecastSum, snapshotDay, snapshotDate(filter))
  }

  /**
   * The customer contact (BT-56, BT-58) of the posted order, with what it leaves empty filled from the account of
   * its customer: the "add from account" button of the order form. Nothing is written, the client takes the three
   * values from the answer.
   *
   * The account is not readable for everybody who edits orders, so this is where its contact data is handed
   * out, and only that: no other field of the account. Restricted to those who may create orders, as the
   * invoice's counterpart (`eInvoiceFromAccount`) is restricted to those who may handle invoices.
   */
  @AccessChecked("DAO: select access + insert access (edit form helper)")
  @PostMapping("customerContactFromAccount")
  fun customerContactFromAccount(@RequestBody postData: PostData<Auftrag>): CustomerContact {
    baseDao.hasLoggedInUserSelectAccess(throwException = true)
    checkLoggedInUserInsertAccess()
    val dto = postData.data
    val account = kontoCache.getKontoIfNotInitialized(kundeCache.getKunde(dto.customer?.id)?.konto)
    return customerContactFromAccount(dto, account)
  }

  /**
   * The sums of an order as they are right now in the form, i.e. computed on the posted state, not on
   * the stored one.
   *
   * Needed because a hand built form has to show the same sums the list and the Wicket page show, and
   * those are calculated server side by [OrderInfo] from the whole order - a client re-implementing that
   * would drift. The cache is no help either: it answers empty sums for an order without an id, and the
   * stored ones for an order whose form the user has changed.
   *
   * Not a `saveOrUpdate` in disguise: nothing is written, so the read access has to be checked here.
   *
   * The invoiced sums are read from [org.projectforge.business.fibu.RechnungCache] by position id, and those
   * ids come from the client. So only the ids of positions of the stored order (read-checked by `find`) are
   * kept; any other id is dropped, otherwise the invoiced sums of foreign orders could be asked for.
   */
  @AccessChecked("DAO: select access; position ids only of the stored order (find)")
  @PostMapping("recalculate")
  fun recalculate(@RequestBody postData: PostData<Auftrag>): OrderSums {
    baseDao.hasLoggedInUserSelectAccess(throwException = true)
    val order = AuftragDO()
    postData.data.copyTo(order)
    if (order.status == null) {
      // E.g. the status field was cleared in the edit form: same preset as for new orders (see newBaseDTO),
      // otherwise OrderInfo.updateFields logs an error.
      order.status = AuftragsStatus.IN_ERSTELLUNG
    }
    val storedPositionIds = order.id?.let { id ->
      baseDao.find(id)?.positionen?.mapNotNull { it.id }?.toSet()
    } ?: emptySet()
    order.positionen?.forEach { position ->
      if (position.id != null && position.id !in storedPositionIds) {
        position.id = null
      }
    }
    val info = Auftrag.calculateOrderInfo(order)
    val period = info.effectivePeriodOfPerformance()
    val cutoff = OrderInfo.invoiceCutoff()
    return OrderSums(
      netSum = info.netSum,
      commissionedNetSum = info.commissionedNetSum,
      akquiseSum = info.akquiseSum,
      invoicedSum = info.invoicedSum,
      notYetInvoicedSum = info.notYetInvoicedSum,
      // Due until the end of the month, as the list statistics count it (AuftragsStatistik).
      toBeInvoicedSum = info.toBeInvoicedSumBy(cutoff),
      personDays = info.personDays,
      weightedProbabilityOfOccurrence = ForecastUtils.getWeightedProbabilityOfAccurence(info),
      vollstaendigFakturiert = info.isVollstaendigFakturiert,
      toBeInvoiced = info.isToBeInvoicedBy(cutoff),
      nextInvoiceDate = if (info.toBeInvoiced) info.nextInvoiceDate else null,
      toBeInvoicedImmediately = info.toBeInvoicedImmediately,
      periodOfPerformanceBegin = period.first,
      periodOfPerformanceEnd = period.second,
      positions = info.infoPositions?.map { position ->
        PositionSums(
          number = position.number,
          netSum = position.netSum,
          invoicedSum = position.invoicedSum,
          notYetInvoicedSum = position.notYetInvoiced,
          toBeInvoiced = info.isPositionToBeInvoicedBy(position, cutoff),
          probabilityOfOccurrence = ForecastUtils.getProbabilityOfAccurence(info, position),
        )
      },
    )
  }

  /** The customer contact of an order (BT-56: person and department, BT-58: email). */
  class CustomerContact(
    val customerContactPerson: String?,
    val customerContactDepartment: String?,
    val customerContactEmail: String?,
  )

  /**
   * The sums of one order.
   *
   * Positions are identified by `number`, not by id: a position the user just added has no id, and
   * number is the key of a position inside its order anyway.
   */
  class OrderSums(
    val netSum: BigDecimal,
    val commissionedNetSum: BigDecimal,
    val akquiseSum: BigDecimal,
    val invoicedSum: BigDecimal,
    val notYetInvoicedSum: BigDecimal,
    val toBeInvoicedSum: BigDecimal,
    val personDays: BigDecimal,
    /**
     * The probability the forecast effectively works with, weighted over the positions' net sums - see
     * [ForecastUtils.getWeightedProbabilityOfAccurence]. Null for an order whose positions have no net sum.
     */
    val weightedProbabilityOfOccurrence: BigDecimal?,
    val vollstaendigFakturiert: Boolean,
    /** Something is to be invoiced until the end of the current month, see [OrderInfo.isToBeInvoicedBy]. */
    val toBeInvoiced: Boolean,
    /** See [OrderInfo.nextInvoiceDate]; null if nothing is to be invoiced. */
    val nextInvoiceDate: LocalDate?,
    /** See [OrderInfo.toBeInvoicedImmediately]. */
    val toBeInvoicedImmediately: Boolean,
    /**
     * Begin of the period of performance over all positions, i.e. the earliest one any of them
     * effectively has - see [effectivePeriodOfPerformance]. Null where neither the order nor a position
     * of its own states one.
     */
    val periodOfPerformanceBegin: LocalDate?,
    /** End of that same period: the latest one any position effectively has. */
    val periodOfPerformanceEnd: LocalDate?,
    val positions: List<PositionSums>?,
  )

  class PositionSums(
    val number: Short?,
    val netSum: BigDecimal,
    val invoicedSum: BigDecimal,
    val notYetInvoicedSum: BigDecimal,
    /**
     * Whether this position is due to be invoiced - see [OrderPositionInfo.recalculateAll]. Unlike
     * [notYetInvoicedSum], which is positive for every commissioned position that is not fully invoiced,
     * this is what marks a position as overdue: the position or its order is closed, or a payment schedule
     * entry of this position has been reached, dated until the end of the current month (see
     * [OrderInfo.isPositionToBeInvoicedBy]).
     */
    val toBeInvoiced: Boolean,
    /**
     * The probability the forecast applies to this position, following from the status of the order and of
     * the position - see [ForecastUtils.getProbabilityOfAccurence]. A factor between 0 and 1.
     */
    val probabilityOfOccurrence: BigDecimal,
  )

  /**
   * The forecast analysis of a stored order as an html fragment, the same one Wicket shows in its modal
   * dialog (`HtmlPreviewModalDialog`).
   *
   * Only the id based overload of [ForecastOrderAnalysis.htmlExport] is exposed: it loads the order
   * through [AuftragDao] and thereby checks the read access, while the `htmlExport(orderInfo)` overload
   * takes an already loaded order and checks nothing.
   *
   * As text/plain: the html is meant for the dialog that inserts it, a browser opening the url directly must not
   * render it.
   */
  @AccessChecked("DAO: AuftragDao.find")
  @GetMapping("forecastAnalysis/{id}", produces = [MediaType.TEXT_PLAIN_VALUE])
  fun forecastAnalysis(@PathVariable("id") id: Long): String {
    return forecastOrderAnalysis.htmlExport(orderId = id)
  }

  /**
   * The statistics tab of an order: the hours booked on its positions' structure elements against the ordered person
   * days, the performance status against what was invoiced, the invoicing per month ([OrderDashboard]). Over the
   * saved order; the time sheets the user may see only.
   */
  @AccessChecked("DAO: AuftragDao.find (AuftragRight); time sheets per row (TimesheetDao.hasUserSelectAccess)")
  @GetMapping("dashboard/{id}")
  fun dashboard(@PathVariable("id") id: Long): ResponseEntity<OrderDashboard> {
    val order = baseDao.find(id) // Throws an AccessException if the user may not read the order.
      ?: return ResponseEntity.notFound().build()
    return ResponseEntity.ok(orderDashboardService.build(order))
  }

  /**
   * The same analysis as raw json, for comparing the forecast against the numbers of an export.
   * Development only, as in Wicket (`AuftragEditPage`, "Export as json (dev)").
   */
  @AccessChecked("Dev mode only + DAO: baseDao.find")
  @GetMapping("forecastAnalysisJson/{id}")
  fun forecastAnalysisJson(@PathVariable("id") id: Long): ResponseEntity<*> {
    if (!SystemStatus.isDevelopmentMode()) {
      return ResponseEntity.notFound().build<Any>()
    }
    val order = baseDao.find(id) // Throws an AccessException if the user may not read the order.
    val analysis = forecastOrderAnalysis.exportOrderAnalysis(id)
      ?: return ResponseEntity.notFound().build<Any>()
    return RestUtils.downloadFile("orderAnalysis-${order?.nummer}.json", JsonUtils.toJson(analysis))
  }

  /**
   * The customers to choose from in the customer filter ([CustomerChecklistFilter]): those of the orders the
   * list's *other* criteria in [filter] match, as Excel's autofilter offers a column's values — with projects
   * chosen, only their customers. Without a filter, those of every order the user may see.
   */
  @AccessChecked("DAO: select access (checklistFilter + getResultList)")
  @PostMapping("customerFilterValues")
  fun customerFilterValues(@RequestBody(required = false) filter: MagicFilter?): List<UIFilterListValue> {
    return CustomerChecklistFilter.valuesOf(customerRefs(filter, CustomerChecklistFilter.FIELD))
  }

  /** The business units to choose from ([BusinessUnitChecklistFilter]), as [customerFilterValues]. */
  @AccessChecked("DAO: select access (checklistFilter + getResultList)")
  @PostMapping("businessUnitFilterValues")
  fun businessUnitFilterValues(@RequestBody(required = false) filter: MagicFilter?): List<UIFilterListValue> {
    return businessUnitFilter.valuesOf(customerRefs(filter, BusinessUnitChecklistFilter.FIELD))
  }

  /** The customers (`kundeId`, `kundeText`) of the orders of a checklist. */
  private fun customerRefs(filter: MagicFilter?, ownField: String): Sequence<CustomerRow> {
    // With the Stichtag, the customers of the snapshot's orders, not of today's.
    snapshotChecklistOrders(filter, ownField)?.let { orders ->
      return orders.map { CustomerRow(it.kunde?.id, it.kunde?.displayName ?: it.kundeText, it.projekt?.id) }
    }
    // Without a customer entity, kundeAsString is the free text itself (see KundeFormatter).
    return checklistOrders(filter, ownField).map { CustomerRow(it.kundeId, it.kundeAsString, it.projektId) }
  }

  /** The projects to choose from in the project filter ([ProjectChecklistFilter]), as [customerFilterValues]. */
  @AccessChecked("DAO: select access (checklistFilter + getResultList)")
  @PostMapping("projectFilterValues")
  fun projectFilterValues(@RequestBody(required = false) filter: MagicFilter?): List<UIFilterListValue> {
    val field = ProjectChecklistFilter.FIELD
    snapshotChecklistOrders(filter, field)?.let { orders ->
      return ProjectChecklistFilter.valuesOf(orders.map { it.projekt?.id })
    }
    return ProjectChecklistFilter.valuesOf(checklistOrders(filter, field).map { it.projektId })
  }

  /** The orders of a checklist ([checklistFilter]) of the Stichtag list, null without the Stichtag. */
  private fun snapshotChecklistOrders(filter: MagicFilter?, ownField: String): Sequence<AuftragDO>? {
    val others = checklistFilter(filter, ownField)
    if (!hasAlternativeList(others)) {
      return null
    }
    return alternativeList(others)?.asSequence()
  }

  /** The orders of a checklist ([checklistFilter]): ids only, the rest comes from [AuftragsCache]. */
  private fun checklistOrders(filter: MagicFilter?, ownField: String): Sequence<OrderInfo> {
    return getResultIds(checklistFilter(filter, ownField)).asSequence().mapNotNull { auftragsCache.getOrderInfo(it) }
  }

  /**
   * Searches order **positions**, for the field of an invoice position that says which order position it
   * bills (Wicket's `AuftragsPositionFormComponent`).
   *
   * Its own endpoint rather than the generic `autosearch`: that one answers `DisplayObject(id,
   * displayName)` over whole orders, while the picker needs positions, and needs the order's id and
   * number per hit as well - the invoice's DTO carries them ([RechnungsPosition.OrderPositionRef]) and
   * the row header links to the order by id.
   *
   * The search itself is Wicket's: the same three fields, `###.##` recognized as a direct hit, and
   * deleted positions left out. `maxResults` bounds what a two character term may produce - the flattened
   * positions of every matching order are easily a few thousand rows.
   *
   * Access is checked twice, and has to be: the category right says whether the user may search orders at
   * all, while [AuftragRight.hasAccess] decides *which* order - a contact person or project manager sees
   * only their own, and a non finance user none that is fully invoiced and older than about five years.
   * The list search filters by it on its own ([BaseDao.select] with `checkAccess`), but the `###.##` hit
   * goes through [AuftragDao.getAuftragsPosition], which queries the database directly and checks nothing,
   * so an order the user may not read would otherwise be named by its number here.
   */
  @AccessChecked("DAO: select access, per order for direct position hits")
  @GetMapping("positionAutosearch")
  fun positionAutosearch(
    @RequestParam("search") search: String?,
    @RequestParam("maxResults", required = false) maxResults: Int?,
  ): List<OrderPositionHit> {
    baseDao.hasLoggedInUserSelectAccess(throwException = true)
    val term = search?.trim()
    if (term.isNullOrEmpty()) {
      return emptyList()
    }
    val limit = maxResults ?: 50
    // "1234.5" names exactly one position, and searching for it as a text would find every order whose
    // title happens to contain the digits instead.
    baseDao.getAuftragsPosition(term)?.let { position ->
      val order = position.auftrag
      // Silently no hit rather than a 403: whether an order with this number exists is itself something
      // the user may not be told, and Wicket's field says "not found" for both cases alike.
      if (!position.deleted && order != null && baseDao.hasLoggedInUserSelectAccess(order, throwException = false)) {
        return listOf(toHit(position))
      }
      return emptyList()
    }
    val filter = BaseSearchFilter()
    filter.searchString = term
    filter.searchFields = POSITION_SEARCH_FIELDS
    return baseDao.select(filter)
      .sortedBy { it.nummer ?: 0 }
      .flatMap { order -> order.positionenExcludingDeleted }
      .take(limit)
      .map { toHit(it) }
  }

  /**
   * One hit of [positionAutosearch]: the reference the invoice position stores, plus the label Wicket's
   * picker shows for it.
   */
  class OrderPositionHit(
    var id: Long? = null,
    var auftragId: Long? = null,
    var auftragNummer: Int? = null,
    var number: Short? = null,
    /**
     * `<order number>.<position number>: <customer> - <project>: <title> / <position number>: <position
     * title>`, as `AuftragsPositionFormComponent.getTooltip` builds it. Formatted here and not in the
     * client: it is a sentence about the order, and the client has only the position.
     */
    var displayName: String? = null,
  )

  private fun toHit(position: AuftragsPositionDO): OrderPositionHit {
    val order = position.auftrag
    val sb = StringBuilder()
    sb.append(order?.nummer).append(".").append(position.number).append(": ")
    if (order?.kunde != null) {
      sb.append(order.kundeAsString)
      order.projekt?.let { sb.append(" - ").append(it.name) }
      sb.append(": ")
    } else if (order?.projekt != null) {
      sb.append(order.projekt?.name).append(": ")
    }
    sb.append(order?.titel).append(" / ").append(position.number)
    if (!position.titel.isNullOrBlank()) {
      sb.append(": ").append(position.titel)
    }
    return OrderPositionHit(
      id = position.id,
      auftragId = order?.id,
      auftragNummer = order?.nummer,
      number = position.number,
      displayName = sb.toString(),
    )
  }

  /**
   * The whole filtered list as the three sheet Excel file Wicket's "Excel export" produces
   * (`AuftragListPage`, [OrderExport]).
   *
   * The rows come from [getResultList], i.e. through the same pipeline the list itself uses
   * (`preProcessMagicFilter` with its synthetic position filters, then `filterList`) - calling
   * `getObjectList` directly would export orders the list doesn't show.
   *
   * An empty result answers 404 rather than a file: Wicket reports it as a form error
   * (`datatable.no-records-found`), and a downloaded file saying "nothing to export" looks like a
   * successful export in the download folder.
   */
  @AccessChecked("DAO: select access (list result filtered by baseDao)")
  @PostMapping(RestPaths.REST_EXCEL_SUB_PATH)
  fun exportAsExcel(@RequestBody filter: MagicFilter): ResponseEntity<*> {
    log.info { "Exporting orders as Excel file." }
    val list = getResultList(filter)
    val xls = orderExport.export(list)
    if (xls == null || xls.isEmpty()) {
      return ResponseEntity.notFound().build<Any>()
    }
    val filename = "ProjectForge-OrderExport_${DateHelper.getDateAsFilenameSuffix(Date())}.xls"
    return RestUtils.downloadFile(filename, xls)
  }

  /**
   * Whether the logged-in user may use [refreshCache]: the order book offers the button to the finance staff only.
   */
  @AccessChecked("Answers only the own FINANCE membership")
  @GetMapping("refreshCacheAccess")
  fun getRefreshCacheAccess(): RefreshCacheAccess {
    return RefreshCacheAccess(orderAccessChecker.isLoggedInUserMemberOfGroup(ProjectForgeGroup.FINANCE_GROUP))
  }

  /**
   * Rebuilds the invoice and order caches, so the invoiced sums and invoice links of the orders reflect the current
   * invoices at once. A manual fallback for the finance staff, who close order positions only after everything
   * invoiced shows up in the order; normally saving an invoice updates the caches by itself.
   *
   * [AuftragsRechnungCache.forceReload] triggers the coupled reload of [AuftragsCache].
   */
  @AccessChecked("FINANCE group")
  @PostMapping("refreshCache")
  fun refreshCache(): RefreshCacheResult {
    orderAccessChecker.checkIsLoggedInUserMemberOfGroup(ProjectForgeGroup.FINANCE_GROUP)
    log.info { "Refreshing order and invoice caches on user request." }
    rechnungCache.forceReload()
    auftragsRechnungCache.forceReload()
    return RefreshCacheResult(translate("fibu.auftrag.refreshCache.done"))
  }

  class RefreshCacheAccess(val access: Boolean)

  class RefreshCacheResult(val message: String)

  /**
   * What the forecast export dialog of the next frontend is preset with, remembered per user.
   *
   * Unlike Wicket, which derives the start month silently from the period of performance filter, the
   * next frontend asks for it: the start date is what the whole sheet is laid out around, so it is a
   * question of the export and not of the list. Storing the answer means it only has to be given once.
   */
  @AccessChecked("DAO: select access (hasLoggedInUserSelectAccess); own user pref")
  @GetMapping("forecastExportSettings")
  fun getForecastExportSettings(): ForecastExportSettings {
    baseDao.hasLoggedInUserSelectAccess(throwException = true)
    val stored = userPrefService.getEntry(category, USER_PREF_PARAM_FORECAST_EXPORT, ForecastExportSettings::class.java)
    return ForecastExportSettings(
      // The same fallback ForecastExport itself uses for a filter without a period of performance.
      startDate = stored?.startDate ?: PFDay.now().beginOfFiscalYear.localDate,
      distributeUnusedBudget = stored?.distributeUnusedBudget
        ?: ForecastOrderPosInfo.defaultDistributeUnusedBudget,
    )
  }

  /**
   * The forecast of the filtered orders as the xlsx file Wicket's "Forecast" button produces
   * ([ForecastExport]), with the start date and the budget variant taken from the dialog instead of from
   * the filter, and remembered for the next time.
   *
   * The settings are stored before the export runs: it is the answer the user gave, and it should be
   * preset next time whether or not there was anything to export.
   */
  @AccessChecked("DAO: select access (list result filtered by baseDao); showAll only for FINANCE/CONTROLLING")
  @PostMapping("exportForecast")
  fun exportForecast(@RequestBody request: ForecastExportRequest): ResponseEntity<*> {
    log.info { "Exporting forecast of orders as Excel file." }
    val settings = request.settings ?: ForecastExportSettings()
    userPrefService.putEntry(category, USER_PREF_PARAM_FORECAST_EXPORT, settings, true)
    val magicFilter = request.filter ?: MagicFilter()
    // The dialog's start date replaces the filter's period of performance, which is what Wicket goes by.
    val xls = forecastExport.xlsExport(
      forecastOrders(magicFilter, settings.startDate),
      startDate = settings.startDate,
      unfiltered = isUnfiltered(magicFilter),
      distributeUnusedBudget = settings.distributeUnusedBudget,
      // With the Stichtag filter, the forecast of that day: the snapshot's orders and the invoices before it, not
      // today's numbers of the orders of then.
      snapshotDate = resolvedSnapshotDate(magicFilter),
    )
    if (xls == null || xls.isEmpty()) {
      return ResponseEntity.notFound().build<Any>()
    }
    return RestUtils.downloadFile(
      forecastExport.getExcelFilename(settings.startDate, settings.distributeUnusedBudget),
      xls,
    )
  }

  /** What the forecast export dialog asks for, and what is remembered of it per user. */
  class ForecastExportSettings(
    /**
     * The month the forecast starts with. [ForecastExport] takes the begin of its month, so any day of
     * it means the same thing.
     */
    var startDate: LocalDate? = null,
    /** See [ForecastOrderPosInfo.distributeUnusedBudget] - the optimistic variant of the forecast. */
    var distributeUnusedBudget: Boolean? = null,
  )

  /**
   * The two halves of a forecast export: what to export and how. Separate objects, so the filter never
   * ends up in what is stored as the user's settings.
   */
  class ForecastExportRequest(
    var filter: MagicFilter? = null,
    var settings: ForecastExportSettings? = null,
  )

  /**
   * The parameters of the forecast charts of `/next/finance/statistics`, remembered per user, as the liquidity
   * forecast tab does. Returns the defaults (begin of the current fiscal year, no plan) if never used.
   */
  @AccessChecked("DAO: select access (hasLoggedInUserSelectAccess); own user pref")
  @GetMapping("forecastChart/settings")
  fun getForecastChartSettings(): ForecastChartSettings {
    baseDao.hasLoggedInUserSelectAccess(throwException = true)
    val stored = userPrefService.getEntry(category, USER_PREF_PARAM_FORECAST_CHART, ForecastChartSettings::class.java)
    return ForecastChartSettings(
      startDate = stored?.startDate ?: PFDay.now().beginOfFiscalYear.localDate,
      planningDate = stored?.planningDate,
      snapshotDate = stored?.snapshotDate,
      distributeUnusedBudget = stored?.distributeUnusedBudget
        ?: ForecastOrderPosInfo.defaultDistributeUnusedBudget,
    )
  }

  /**
   * The monthly totals of the forecast charts ('Grafiken 1' of the forecast Excel export) of the orders of the
   * order statistics filter ([ForecastExport.chartData], [forecastOrders]): business units, customers and
   * projects only ([OrderStatisticsFilterService.statisticsFilter]), the period given by the start date.
   * Filter and parameters are remembered for the next time. The months are empty if neither order positions
   * nor invoices were found.
   */
  @AccessChecked("DAO: select access (list result filtered by baseDao)")
  @PostMapping("forecastChart")
  fun forecastChart(@RequestBody request: ForecastChartRequest): ForecastChartData {
    baseDao.hasLoggedInUserSelectAccess(throwException = true)
    val settings = request.settings()
    userPrefService.putEntry(category, USER_PREF_PARAM_FORECAST_CHART, settings, true)
    val magicFilter = statisticsFilterService.saveCurrentFilter(request.filter ?: MagicFilter())
    // Empty months (instead of no body) if neither order positions nor invoices were found:
    return forecastStatistics(magicFilter, settings)?.chart
      ?: ForecastChartData(
        emptyList(), emptyMap(), emptyList(), emptyList(), emptyList(), emptyList(), null, null,
      )
  }

  /**
   * The rows behind the forecast charts ([ForecastTables]) of the same request as [forecastChart], from the same
   * cached calculation. Stores neither filter nor parameters: that's what [forecastChart] does.
   */
  @AccessChecked("DAO: select access (list result filtered by baseDao); cache key includes the user")
  @PostMapping("forecastChart/tables")
  fun forecastTables(@RequestBody request: ForecastChartRequest): ForecastTables {
    baseDao.hasLoggedInUserSelectAccess(throwException = true)
    val settings = request.settings()
    val magicFilter = OrderStatisticsFilterService.statisticsFilter(request.filter)
    return forecastStatistics(magicFilter, settings)?.tables ?: ForecastTables.EMPTY
  }

  /** The forecast of the order statistics, cached per user, filter and parameters ([OrderStatisticsCache]). */
  private fun forecastStatistics(magicFilter: MagicFilter, settings: ForecastChartSettings): ForecastStatistics? {
    val key = statisticsCacheKey(
      OrderStatisticsCache.Kind.FORECAST,
      magicFilter,
      settings.startDate,
      settings.planningDate,
      settings.distributeUnusedBudget,
      settings.snapshotDate,
    )
    return orderStatisticsCache.get(key) {
      val usesSnapshots = settings.planningDate != null || settings.snapshotDate != null
      forecastExport.statistics(
        forecastOrders(magicFilter, settings.startDate),
        startDate = settings.startDate,
        unfiltered = isUnfiltered(magicFilter),
        planningDate = settings.planningDate,
        distributeUnusedBudget = settings.distributeUnusedBudget,
        snapshotDate = settings.snapshotDate,
        deletedOrderIds = if (usesSnapshots) deletedForecastOrderIds(magicFilter, settings.startDate) else emptySet(),
      )
    }
  }

  private fun statisticsCacheKey(
    kind: OrderStatisticsCache.Kind,
    magicFilter: MagicFilter,
    startDate: LocalDate?,
    planningDate: LocalDate? = null,
    distributeUnusedBudget: Boolean? = null,
    snapshotDate: LocalDate? = null,
  ): OrderStatisticsCache.Key {
    return OrderStatisticsCache.Key(
      userId = ThreadLocalUserContext.loggedInUserId,
      locale = ThreadLocalUserContext.locale,
      kind = kind,
      filter = OrderStatisticsCache.filterKey(magicFilter),
      startDate = startDate,
      planningDate = planningDate,
      distributeUnusedBudget = distributeUnusedBudget,
      snapshotDate = snapshotDate,
    )
  }

  /**
   * The orders of a forecast: those the list shows for [magicFilter] (the same pipeline as the list and
   * [exportAsExcel], [getResultList]), except for the period of performance, replaced by one reaching 3 years
   * back from [startDate] without end: the invoices of the two prior years must find their orders (see
   * `ForecastExport.buildQueryFilter`).
   *
   * [magicFilter] itself is left untouched.
   */
  private fun forecastOrders(magicFilter: MagicFilter, startDate: LocalDate?): List<AuftragDO> {
    return getResultList(forecastFilter(magicFilter, startDate))
  }

  /**
   * The ids of the orders [forecastOrders] would return if they weren't deleted: the order book snapshots of the
   * plan and of a forecast of a past date still hold them ([ForecastExport.statistics]).
   */
  private fun deletedForecastOrderIds(magicFilter: MagicFilter, startDate: LocalDate?): Set<Long> {
    val filter = forecastFilter(magicFilter, startDate)
    filter.entries.removeIf { it.field == "deleted" }
    filter.entries.add(MagicFilterEntry("deleted", "true"))
    return getResultIds(filter).toSet()
  }

  private fun forecastFilter(magicFilter: MagicFilter, startDate: LocalDate?): MagicFilter {
    val filter = magicFilter.clone()
    filter.entries.removeIf { it.field == PERIOD_OF_PERFORMANCE_FILTER || it.field == MagicFilter.PAGINATION_PAGE_SIZE }
    val from = PFDay.fromOrNull(startDate)?.beginOfMonth ?: PFDay.now().beginOfFiscalYear
    filter.entries.add(MagicFilterEntry(PERIOD_OF_PERFORMANCE_FILTER).also {
      it.value.fromValue = from.plusYears(-3).isoString
    })
    return filter
  }

  /** What the forecast charts tab asks for, and what is remembered of it per user. */
  class ForecastChartSettings(
    /** The month the forecast starts with (any day of it). */
    var startDate: LocalDate? = null,
    /** The date of the order book snapshot to take as plan (the closest one is used), or null for no plan. */
    var planningDate: LocalDate? = null,
    /**
     * Optimistic (true) or conservative (false) forecast, see [ForecastOrderPosInfo.distributeUnusedBudget].
     * Only the conservative one shows lost budget warnings, the optimistic one distributes the unused budget.
     */
    var distributeUnusedBudget: Boolean? = null,
    /**
     * The date of the order book snapshot to calculate the forecast from (the closest one is used), or null for the
     * current order book.
     */
    var snapshotDate: LocalDate? = null,
  )

  class ForecastChartRequest(
    var filter: MagicFilter? = null,
    var startDate: LocalDate? = null,
    var planningDate: LocalDate? = null,
    var distributeUnusedBudget: Boolean? = null,
    var snapshotDate: LocalDate? = null,
  ) {
    /** The parameters of this request, the defaults filled in. */
    fun settings() = ForecastChartSettings(
      startDate = startDate ?: PFDay.now().beginOfFiscalYear.localDate,
      planningDate = planningDate,
      distributeUnusedBudget = distributeUnusedBudget ?: ForecastOrderPosInfo.defaultDistributeUnusedBudget,
      snapshotDate = snapshotDate,
    )
  }

  /**
   * The start date of the contribution margin tab of `/next/finance/statistics`, remembered per user. Returns the
   * default (begin of the current fiscal year) if never used.
   */
  @AccessChecked("contributionMarginService.checkAccess (fibu, project manager/assistant)")
  @GetMapping("contributionMargin/settings")
  fun getContributionMarginSettings(): ContributionMarginSettings {
    contributionMarginService.checkAccess()
    val stored = userPrefService.getEntry(
      category,
      USER_PREF_PARAM_CONTRIBUTION_MARGIN,
      ContributionMarginSettings::class.java
    )
    return ContributionMarginSettings(startDate = stored?.startDate ?: PFDay.now().beginOfFiscalYear.localDate)
  }

  /**
   * The contribution margin ([ContributionMarginService.calculate]) of the projects of the orders of the order
   * statistics filter, for the 12 months from the start date on and the two previous years. The orders are
   * queried as for [forecastChart]. Project managers get only their own projects and those of the orders
   * they are a contact person of ([ContributionMarginService.allowedProjectIds]). Filter and start date are remembered for the next time.
   */
  @AccessChecked("contributionMarginService.checkAccess + allowed projects + DAO select")
  @PostMapping("contributionMargin")
  fun contributionMargin(@RequestBody request: ContributionMarginRequest): ContributionMarginData {
    contributionMarginService.checkAccess()
    val startDate = request.startDate ?: PFDay.now().beginOfFiscalYear.localDate
    userPrefService.putEntry(
      category,
      USER_PREF_PARAM_CONTRIBUTION_MARGIN,
      ContributionMarginSettings(startDate),
      true
    )
    val magicFilter = statisticsFilterService.saveCurrentFilter(request.filter ?: MagicFilter())
    return contributionMarginResult(magicFilter, startDate).data
  }

  /**
   * The rows behind the contribution margin ([ContributionMarginDetails]) of the same request as
   * [contributionMargin], from the same cached calculation. Stores neither filter nor start date.
   */
  @AccessChecked("contributionMarginService.checkAccess + allowed projects + DAO select; cache key includes the user")
  @PostMapping("contributionMargin/details")
  fun contributionMarginDetails(@RequestBody request: ContributionMarginRequest): ContributionMarginDetails {
    contributionMarginService.checkAccess()
    val startDate = request.startDate ?: PFDay.now().beginOfFiscalYear.localDate
    val magicFilter = OrderStatisticsFilterService.statisticsFilter(request.filter)
    return contributionMarginResult(magicFilter, startDate).details
  }

  /**
   * The contribution margin of the same request as [contributionMargin] broken down by orders or tasks
   * ([ContributionMarginService.calculateBreakdown]), for the same projects. Stores neither filter nor start date.
   */
  @AccessChecked("contributionMarginService.checkAccess + allowed projects + DAO select; cache key includes the user")
  @PostMapping("contributionMargin/breakdown")
  fun contributionMarginBreakdown(@RequestBody request: ContributionMarginRequest): ContributionMarginBreakdown {
    contributionMarginService.checkAccess()
    val startDate = request.startDate ?: PFDay.now().beginOfFiscalYear.localDate
    val magicFilter = OrderStatisticsFilterService.statisticsFilter(request.filter)
    val level = request.level ?: ContributionMarginLevel.ORDER
    val kind = when (level) {
      ContributionMarginLevel.ORDER -> OrderStatisticsCache.Kind.CONTRIBUTION_MARGIN_BY_ORDER
      ContributionMarginLevel.TASK -> OrderStatisticsCache.Kind.CONTRIBUTION_MARGIN_BY_TASK
    }
    return orderStatisticsCache.get(statisticsCacheKey(kind, magicFilter, startDate)) {
      val orders = forecastOrders(magicFilter, startDate)
      contributionMarginService.calculateBreakdown(contributionMarginService.allowedProjectIds(orders), startDate, level)
    }
  }

  /** The contribution margin of the order statistics, cached per user, filter and start date. */
  private fun contributionMarginResult(magicFilter: MagicFilter, startDate: LocalDate): ContributionMarginResult {
    val key = statisticsCacheKey(OrderStatisticsCache.Kind.CONTRIBUTION_MARGIN, magicFilter, startDate)
    return orderStatisticsCache.get(key) {
      // The orders as for the forecast charts (reaching back beyond the two comparison years).
      val orders = forecastOrders(magicFilter, startDate)
      val projectIds = contributionMarginService.allowedProjectIds(orders)
      contributionMarginService.calculateWithDetails(projectIds, startDate).also {
        it.data.ordersWithoutProject = orders.count { order -> order.projekt == null }
        it.data.projectsWithoutAccess = orders.mapNotNull { order -> order.projekt?.id }.toSet().size - projectIds.size
      }
    }
  }

  /** The grouping and the switches of the bubble chart of the contribution margin tab, remembered per user. */
  @AccessChecked("contributionMarginService.checkAccess (fibu, project manager/assistant)")
  @GetMapping("contributionMargin/bubbles/settings")
  fun getContributionMarginBubbleSettings(): ContributionMarginBubbleSettings {
    contributionMarginService.checkAccess()
    val stored = userPrefService.getEntry(
      category,
      USER_PREF_PARAM_CONTRIBUTION_MARGIN_BUBBLES,
      ContributionMarginBubbleSettings::class.java
    )
    return ContributionMarginBubbleSettings(
      grouping = stored?.grouping ?: ContributionMarginBubbleGrouping.PROJECT_GROUP,
      includeOthers = stored?.includeOthers ?: false,
      showProjects = stored?.showProjects ?: true,
    )
  }

  /**
   * The bubble chart of the contribution margin tab ([ContributionMarginService.bubbles]): the projects of
   * [contributionMargin], grouped by the requested grouping. With `includeOthers`, also the projects of the orders
   * the filter selects regardless of the user's access and of its project filter (all of a business unit, a customer, …), but anonymous:
   * their bubbles have neither label nor project count, and no id or name of them leaves the server. Grouping and
   * switch are remembered for the next time, the filter isn't (it's stored by [contributionMargin]).
   */
  @AccessChecked("contributionMarginService.checkAccess + allowed projects; the others only anonymous sums")
  @PostMapping("contributionMargin/bubbles")
  fun contributionMarginBubbles(@RequestBody request: ContributionMarginBubbleRequest): ContributionMarginBubbles {
    contributionMarginService.checkAccess()
    val startDate = request.startDate ?: PFDay.now().beginOfFiscalYear.localDate
    val settings = ContributionMarginBubbleSettings(
      grouping = request.grouping ?: ContributionMarginBubbleGrouping.PROJECT_GROUP,
      includeOthers = request.includeOthers == true,
      showProjects = request.showProjects == true,
    )
    userPrefService.putEntry(category, USER_PREF_PARAM_CONTRIBUTION_MARGIN_BUBBLES, settings, true)
    val magicFilter = OrderStatisticsFilterService.statisticsFilter(request.filter)
    val own = contributionMarginResult(magicFilter, startDate).data
    val others = if (settings.includeOthers == true) otherProjectsContributionMargin(magicFilter, startDate) else null
    return contributionMarginService.bubbles(own, others, settings.grouping!!)
  }

  /**
   * The contribution margin of the projects of the orders [magicFilter] selects, ignoring its project filter, but
   * the user may not see: the orders are selected without access check. Only for anonymous comparison ([contributionMarginBubbles]).
   */
  private fun otherProjectsContributionMargin(magicFilter: MagicFilter, startDate: LocalDate): ContributionMarginData {
    val key = statisticsCacheKey(OrderStatisticsCache.Kind.CONTRIBUTION_MARGIN_OTHERS, magicFilter, startDate)
    return orderStatisticsCache.get(key) {
      // Without the project filter: the others are meant to be projects other than the chosen ones. Business unit
      // and customer stay.
      val filter = forecastFilter(magicFilter, startDate)
      filter.entries.removeIf { it.field == ProjectChecklistFilter.FIELD }
      filter.autoWildcardSearch = true
      fixMagicFilterFromClient(filter)
      val (queryFilter, customResultFilters) = buildQueryFilter(this, baseDao, filter)
      val allProjectIds = baseDao.select(queryFilter, customResultFilters, checkAccess = false)
        .mapNotNull { it.projekt?.id }.toSet()
      val ownProjectIds = contributionMarginService.allowedProjectIds(forecastOrders(magicFilter, startDate))
      contributionMarginService.calculate(allProjectIds - ownProjectIds, startDate)
    }
  }

  class ContributionMarginBubbleSettings(
    var grouping: ContributionMarginBubbleGrouping? = null,
    /** Whether the projects the user may not see are shown as well, anonymous. */
    var includeOthers: Boolean? = null,
    /**
     * Whether the own bubbles are labelled with their short title and DB %, "show titles", on by default (only
     * the client uses it, remembered here; the name is kept for the stored preferences).
     */
    var showProjects: Boolean? = null,
  )

  class ContributionMarginBubbleRequest(
    var filter: MagicFilter? = null,
    var startDate: LocalDate? = null,
    var grouping: ContributionMarginBubbleGrouping? = null,
    var includeOthers: Boolean? = null,
    var showProjects: Boolean? = null,
  )

  /** What the contribution margin tab asks for, and what is remembered of it per user. */
  class ContributionMarginSettings(
    /** The first month of the 12 months shown (any day of it). */
    var startDate: LocalDate? = null,
  )

  class ContributionMarginRequest(
    var filter: MagicFilter? = null,
    var startDate: LocalDate? = null,
    /** The breakdown of [contributionMarginBreakdown], orders by default. */
    var level: ContributionMarginLevel? = null,
  )

  /** Whether the list page offers the contribution margin tab (see [ContributionMarginService.hasAccess]). */
  override fun addVariablesForListPage(): Map<String, Any> {
    return mapOf("contributionMargin" to runCatching { contributionMarginService.hasAccess() }.getOrDefault(false))
  }

  companion object {
    /**
     * The customer contact of [dto], each value an empty one of it takes from [account]. Without an account the
     * contact stays as it is.
     *
     * `internal` and in the companion object: it needs nothing of the Spring context, so it is testable without one.
     */
    internal fun customerContactFromAccount(dto: Auftrag, account: KontoDO?): CustomerContact {
      fun fill(current: String?, value: String?): String? {
        if (!current.isNullOrBlank()) return current
        return value?.takeIf { it.isNotBlank() } ?: current
      }
      return CustomerContact(
        customerContactPerson = fill(dto.customerContactPerson, account?.contactPerson),
        customerContactDepartment = fill(dto.customerContactDepartment, account?.contactDepartment),
        customerContactEmail = fill(dto.customerContactEmail, account?.contactEmail),
      )
    }

    private val customerFilter = CustomerChecklistFilter("order/customerFilterValues")
    private val businessUnitFilter = BusinessUnitChecklistFilter("order/businessUnitFilterValues")
    private val projectFilter = ProjectChecklistFilter("order/projectFilterValues")

    /**
     * The filter fields of the order statistics page ([OrderStatisticsRest]): the business unit (if any are
     * configured), customer and project filter of the list, with the same value endpoints.
     */
    internal fun statisticsFilterElements(): List<UIFilterListElement> =
      listOfNotNull(businessUnitFilter.element(), customerFilter.element(), projectFilter.element())

    /**
     * A new order built from this one, as `OutgoingInvoiceEntityRest.prepareInvoiceClone` builds a new
     * invoice — the clone is a fresh draft, not a copy of what the original earned:
     * - No number: [AuftragDO.nummer] is handed out once and per order, so a clone gets a new one on its
     *   first save ([OrderEntityRest.transformForDB] -> `AuftragDao.getNextNumber`).
     * - A fresh draft: [AuftragsStatus.IN_ERSTELLUNG] and dated today (date of entry and of offer), with
     *   the date of decision and the date of assignment cleared — those belong to the original's history.
     * - No customer reference ([AuftragDO.referenz]) and no customer order number ([AuftragDO.customerOrderNumber], also
     *   of the positions): both belong to the original order. Contract number, cost center and contact stay.
     * - No attachments: the files live in the file store under the old order's id and are not copied.
     * - Every position and payment schedule loses its id, so the save writes new rows and
     *   [assignNumbersToNewRows] numbers them from 1. Positions the user marked deleted are left out
     *   entirely — they are on their way out of the *old* order and mean nothing in a new one. The `number`
     *   is kept: it is the placeholder [assignNumbersToNewRows] renumbers by, and a payment schedule points
     *   at its position by that number, so keeping both keeps the schedule pointing at the right position.
     * - Nothing invoiced: the positions' and schedules' `vollstaendigFakturiert` flag is cleared (only the
     *   accounting staff may set it, see [Auftrag.vollstaendigFakturiertWriteAccess]), a schedule is not
     *   `reached`, and the read-only invoice references a position carries ([AuftragsPosition.invoicedSum]
     *   & co.) are dropped — they are the *old* order's invoices, and the recalculate endpoint fills the
     *   sums the form shows anyway.
     *
     * The read-only sums of the order are left as they are: the form asks the recalculate endpoint for them
     * as soon as it is shown, and they are no part of what is saved.
     *
     * `internal` and in the companion object rather than a method, as [assignNumbersToNewRows]: it needs
     * nothing of the instance, and [today] as a parameter is what makes it testable without a Spring
     * context (`AuftragDtoTest`).
     *
     * @param dto The copy, already stripped of id, deleted flag and timestamps by
     * `AbstractEntityRest.prepareClone`.
     */
    internal fun prepareOrderClone(dto: Auftrag, today: LocalDate): Auftrag {
      dto.nummer = null
      dto.status = AuftragsStatus.IN_ERSTELLUNG
      dto.erfassungsDatum = today
      dto.angebotsDatum = today
      dto.entscheidungsDatum = null
      dto.beauftragungsDatum = null
      dto.referenz = null
      dto.customerOrderNumber = null
      dto.attachments = null
      dto.attachmentsCounter = null
      dto.attachmentsSize = null
      dto.positionen = dto.positionen?.filter { !it.deleted }?.onEach { position ->
        position.id = null
        position.customerOrderNumber = null
        position.vollstaendigFakturiert = false
        position.invoicedSum = null
        position.notInvoicedSum = null
        position.fehlbetrag = null
        position.invoices = null
        position.invoicedElsewhere = false
      }?.toMutableList()
      dto.paymentSchedules = dto.paymentSchedules?.filter { !it.deleted }?.onEach { schedule ->
        schedule.id = null
        schedule.reached = false
        schedule.vollstaendigFakturiert = false
      }?.toMutableList()
      return dto
    }

    /**
     * What [positionAutosearch] matches a term against, the three fields of
     * `AuftragsPositionFormComponent`: the formatted number of the order, its project and its customer.
     */
    private val POSITION_SEARCH_FIELDS = arrayOf("nummerAsString", "projekt.name", "kunde.name")

    /**
     * True, if [magicFilter] narrows the order book by nothing but the criteria a forecast replaces or
     * leaves out (period of performance, state): the forecast is then the one of the whole order book,
     * which includes the invoices without any order (see `ForecastExport.chartData`).
     */
    internal fun isUnfiltered(magicFilter: MagicFilter): Boolean {
      return magicFilter.searchString.isNullOrBlank() && magicFilter.entries.none {
        // The Stichtag says which state of the order book, not which part of it.
        it.isCriterion && it.field != PERIOD_OF_PERFORMANCE_FILTER && it.field != SNAPSHOT_DATE_FILTER &&
            it.field !in FORECAST_STATE_FIELDS
      }
    }

    /**
     * The criteria of the order's current state (order status, invoiced status). The forecast Excel export
     * applies them, but they don't make it the forecast of a part of the order book ([isUnfiltered]).
     */
    internal val FORECAST_STATE_FIELDS = setOf("status", "fakturiert")

    /**
     * Numbers the rows the client added, leaving every stored row untouched: `number` is what the
     * collection handler matches a posted row against its database row by, and `AuftragRight` looks a
     * position up by number to protect `vollstaendigFakturiert` — renumbering an existing position would
     * make both compare the wrong pairs.
     *
     * A payment schedule points at a position by number as well, so a schedule referring to a position
     * that just got its number has to follow. The old number of a new position is the placeholder the
     * client gave it — the next free one as far as the form can tell (see `nextPositionNumber` of the
     * next frontend), so that an instalment can refer to a position before it is saved — which is why
     * the mapping is built before anything is renumbered.
     *
     * The next free number is taken from the **stored** positions only: the placeholders are the
     * client's guess and are about to be replaced, so counting them in would leave a gap for every new
     * row (and, for a brand new order, start its positions above 1). The payment schedules follow the
     * same rule, because the client numbers a new instalment as well now — it shows that number in the
     * row's header, and a preview differing from what is stored would be worse than none.
     *
     * A stored row that the client marked deleted still counts: its number stays taken (the row remains
     * in the database, `UNIQUE(auftrag_id, number)`, and `payment#<number>` is its history key), so a
     * number is never reused — a gap is the record of what was deleted, and the next frontend offers to
     * bring such a row back (see `RepeatableList`).
     *
     * `internal` and in the companion object rather than a private method: it needs nothing of the
     * instance, and this is what the numbering of a whole posted order can be tested through
     * (`AuftragDtoTest`) without a Spring context.
     */
    internal fun assignNumbersToNewRows(order: AuftragDO) {
      val positions = order.positionen
      if (positions != null) {
        val storedNumbers = positions.filter { it.id != null }.map { it.number }.toSet()
        var nextNumber = (storedNumbers.maxOrNull() ?: 0).toInt()
        val renumbered = mutableMapOf<Short, Short>()
        positions.filter { it.id == null }.forEach { position ->
          val oldNumber = position.number
          position.number = (++nextNumber).toShort()
          // A placeholder colliding with a stored position's number is not mapped: the schedules
          // pointing at that number mean the stored position, which keeps its number.
          if (oldNumber != position.number && oldNumber !in storedNumbers) {
            renumbered[oldNumber] = position.number
          }
        }
        order.paymentSchedules?.forEach { schedule ->
          schedule.positionNumber?.let { positionNumber ->
            renumbered[positionNumber]?.let { schedule.positionNumber = it }
          }
        }
      }
      // Outside the positions branch: an order may carry a payment schedule and no position of its own
      // (the instalments then refer to nothing), and its new rows still need a number.
      val schedules = order.paymentSchedules ?: return
      var nextScheduleNumber = (schedules.filter { it.id != null }.maxOfOrNull { it.number } ?: 0).toInt()
      schedules.filter { it.id == null }.forEach { schedule ->
        schedule.number = (++nextScheduleNumber).toShort()
      }
    }

    /**
     * The sort ids no database column can answer, and the value each one sorts by (see [filterList]).
     *
     * The ids are the DTO's property names, which is what the list's columns are declared by
     * (`order.page.tsx`) — and what the Wicket list declares as its sort properties too, since
     * [AuftragDO] carries the same names as deprecated getters over `info`.
     *
     * `pos` is the one that is not the value it shows: the cell reads "#3", and comparing that as a string
     * would put #10 before #2. It sorts by the count, and by the same count the cell shows — the deleted
     * positions left out.
     *
     * The customer and the project sort by their `displayName`, which is the string the cell shows: the
     * row carries nothing else of them ([Auftrag.copyFrom4ListRow]). Both are read through [PfCaches] —
     * [filterList] runs before the rows are mapped, so the two relations are still lazy proxies here, and
     * a `displayName` off a proxy would be a select per row. The free text customer stands in for an
     * order naming a customer that is not in the list, as the cell does.
     *
     * `assignedPersons` is deliberately absent: it is a `@Transient` getter of [AuftragDO], so reflection
     * reads it, and it costs a `UserGroupCache` lookup per user rather than a map lookup — the default
     * path handles it. It resolves against the entity, so the sort reaches the query and only its own
     * `addOrder` fails.
     */
    /**
     * The computed columns, keyed by the property `order.page.tsx` sorts by, each reading its value from an
     * [OrderInfo] — a map lookup in [AuftragsCache], no database column and no entity load. Defined over
     * [OrderInfo] rather than [AuftragDO] so the two callers share one definition and cannot drift:
     * [filterList] sorts the loaded order list (each order's info via the cache) for the non-paged `POST
     * list`, and [sortIds] sorts the materialized id list (each id's info via the cache) for server-side
     * paging — the paged result must be the same rows in the same order as `POST list` (see
     * `dev-docs/next/list-paging.md`).
     *
     * The customer and the project sort by the very string the cell shows — the `displayName` of the cached
     * [org.projectforge.business.fibu.kunde.KundeDO]/[org.projectforge.business.fibu.ProjektDO], formatted by
     * `KostFormatter` out of number and name ("473 - Air Liquide"), left padded so ordering by the string
     * orders by the number. With no customer, [OrderInfo.kundeAsString] is the free-text customer, which is
     * what the cell shows then.
     */
    private val COMPUTED_SORT_PROPERTIES = mapOf<String, (OrderInfo) -> Comparable<*>?>(
      Auftrag::nettoSumme.name to { it.netSum },
      Auftrag::beauftragtNettoSumme.name to { it.commissionedNetSum },
      Auftrag::fakturiertSum.name to { it.invoicedSum },
      Auftrag::zuFakturierenSum.name to { it.notYetInvoicedSum },
      Auftrag::fehlbetrag.name to { it.fehlbetrag },
      Auftrag::personDays.name to { it.personDays },
      // Immediately due orders first, then by date; orders with nothing to invoice have no value.
      Auftrag::nextInvoiceDate.name to { info ->
        if (info.toBeInvoiced) (if (info.toBeInvoicedImmediately) LocalDate.MIN else info.nextInvoiceDate) else null
      },
      Auftrag::pos.name to { info ->
        info.infoPositions?.count { !it.deleted } ?: 0
      },
      CUSTOMER_SORT_PROPERTY to { info ->
        PfCaches.instance.getKunde(info.kundeId)?.displayName ?: info.kundeAsString
      },
      PROJECT_SORT_PROPERTY to { info ->
        PfCaches.instance.getProjekt(info.projektId)?.displayName
      },
    )

    /** Sort ids of the customer and the project column, as `order.page.tsx` declares them. */
    private const val CUSTOMER_SORT_PROPERTY = "kunde.displayName"
    private const val PROJECT_SORT_PROPERTY = "projekt.displayName"

    /**
     * Id of the combined period-of-performance filter — a pseudo field, standing for a criterion over
     * [PERIOD_OF_PERFORMANCE_FIELDS] (see [addPeriodOfPerformanceCriterion]).
     */
    internal const val PERIOD_OF_PERFORMANCE_FILTER = "periodOfPerformance"

    /** Id of the next-invoice-date filter, see [AuftragNextInvoiceDateFilter]. */
    internal const val NEXT_INVOICE_DATE_FILTER = "nextInvoiceDate"

    /** Id of the Stichtag filter, see [OrderSnapshotList]. */
    internal const val SNAPSHOT_DATE_FILTER = "snapshotDate"

    /** Id of the forecast period filter, see [AuftragForecastPeriodFilter]. */
    internal const val FORECAST_PERIOD_FILTER = "forecastPeriod"

    /** The two date properties the combined filter replaces in the filter field list. */
    private val PERIOD_OF_PERFORMANCE_FIELDS = setOf("periodOfPerformanceBegin", "periodOfPerformanceEnd")

    /**
     * The person fields offered as a user picker, each with the i18n key of its label (see [addMagicFilterElements] and [preProcessMagicFilter]).
     */
    private val USER_FILTER_FIELDS = listOf(
      "contactPerson" to "contactPerson",
      ADDITIONAL_CONTACTS_FILTER to "fibu.auftrag.additionalContacts",
    )

    /** Id of the additional contacts filter, matched via [AuftragsCache.getOrderIdsWithAdditionalContact]. */
    private const val ADDITIONAL_CONTACTS_FILTER = "additionalContacts"

    /** The former manager fields of an order, replaced by its additional contacts. */
    private val LEGACY_USER_FILTER_FIELDS = listOf("projectManager", "headOfBusinessManager", "salesManager")

    /** User pref name of the forecast export dialog's settings, stored in the `order` area. */
    private const val USER_PREF_PARAM_FORECAST_EXPORT = "forecastExport"
    private const val USER_PREF_PARAM_FORECAST_CHART = "forecastChart"
    private const val USER_PREF_PARAM_CONTRIBUTION_MARGIN = "contributionMargin"
    private const val USER_PREF_PARAM_CONTRIBUTION_MARGIN_BUBBLES = "contributionMarginBubbles"
  }
}
