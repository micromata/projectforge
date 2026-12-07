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

package org.projectforge.business.fibu

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.databind.annotation.JsonSerialize
import jakarta.persistence.Transient
import io.github.oshai.kotlinlogging.KotlinLogging
import org.projectforge.common.StringHelper2
import org.projectforge.common.anots.PropertyInfo
import org.projectforge.common.extensions.abbreviate
import org.projectforge.framework.i18n.I18nHelper
import org.projectforge.framework.json.IdOnlySerializer
import org.projectforge.framework.persistence.user.entities.PFUserDO
import org.projectforge.framework.time.PFDay
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate
import java.util.*

private val log = KotlinLogging.logger {}

/**
 * Information about an order with additional calculated values.
 * @see OrderInfo.calculateAll
 */
class OrderInfo : Serializable {
    class PaymentScheduleInfo(schedule: PaymentScheduleDO) : Serializable {
        val id = schedule.id
        val number = schedule.number
        val positionNumber = schedule.positionNumber
        val amount = schedule.amount
        val reached = schedule.reached
        val scheduleDate = schedule.scheduleDate

        /**
         * Not deleted and amount is given > 0,00.
         */
        val valid = !schedule.deleted && amount != null && amount > BigDecimal.ZERO
        val vollstaendigFakturiert = schedule.vollstaendigFakturiert
        val comment = schedule.comment.abbreviate(30)
        val toBeInvoiced: Boolean
            get() = !vollstaendigFakturiert && valid && reached
    }

    var id: Long? = null
    var deleted: Boolean = false
    var nummer: Int? = null
    var titel: String? = null
    var status = AuftragsStatus.POTENZIAL
    var angebotsDatum: LocalDate? = null
    var created: Date? = null
    var erfassungsDatum: LocalDate? = null
    var entscheidungsDatum: LocalDate? = null
    var kundeId: Long? = null
    var kundeAsString: String? = null

    /** The free-text customer of an order without a customer entity, for the order access grants. */
    var kundeText: String? = null
    var projektId: Long? = null
    var projektAsString: String? = null
    var probabilityOfOccurrence: Int? = null
    var forecastType: AuftragForecastType? = null
    var periodOfPerformanceBegin: LocalDate? = null
    var periodOfPerformanceEnd: LocalDate? = null

    @JsonSerialize(using = IdOnlySerializer::class)
    var contactPerson: PFUserDO? = null

    /**
     * @see AuftragDO.additionalContactUserIds
     */
    var additionalContactUserIds: String? = null
    var bemerkung: String? = null
    var statusBeschreibung: String? = null
    var paymentScheduleEntries: Collection<PaymentScheduleInfo>? = null

    /**
     * The positions (not deleted) of the order with additional information.
     * If not set (e.g. by OrderbookSnapshot), the positions will be lazy loaded from cache.
     */
    var infoPositions: Collection<OrderPositionInfo>? = null
        get() = if (field != null || snapshotDate != null) field else AuftragsCache.instance.getOrderPositionInfosByAuftragId(
            id
        )
        set(value) {
            field = value







        }

    /**
     * If given, the order was loaded from a snapshot. Therefore, no recalculation should be done.
     */
    var snapshotDate: LocalDate? = null

    fun getPaymentScheduleEntriesOfPosition(pos: OrderPositionInfo): Collection<PaymentScheduleInfo>? {
        return paymentScheduleEntries?.filter { it.positionNumber == pos.number }
    }

    fun updateFields(order: AuftragDO, paymentSchedules: Collection<PaymentScheduleDO>? = null) {
        id = order.id
        deleted = order.deleted
        nummer = order.nummer
        titel = order.titel
        order.status.let {
            if (it != null) {
                status = it
            } else if (order.id != null) {
                // Only for stored orders: an unsaved one (e.g. the sums of the next edit form, see
                // Auftrag.calculateOrderInfo) may have no status yet, the default POTENZIAL is fine for it.
                log.error { "Order without status: $order shouldn't occur. Assuming POTENZIAL." }
            }
        }
        angebotsDatum = order.angebotsDatum
        created = order.created
        erfassungsDatum = order.erfassungsDatum
        entscheidungsDatum = order.entscheidungsDatum
        // Use nummer (the real @Id of KundeDO) instead of the transient id alias: reading id would call a
        // non-identifier getter on the lazy proxy and force a per-order "where pk=?" load (N+1). See KundeDO.
        kundeId = order.kunde?.nummer
        kundeAsString = order.kundeAsString
        kundeText = order.kundeText
        projektId = order.projekt?.id
        projektAsString = order.projektAsString
        probabilityOfOccurrence = order.probabilityOfOccurrence
        forecastType = order.forecastType
        periodOfPerformanceBegin = order.periodOfPerformanceBegin
        periodOfPerformanceEnd = order.periodOfPerformanceEnd
        contactPerson = order.contactPerson
        additionalContactUserIds = order.additionalContactUserIds
        bemerkung = order.bemerkung.abbreviate(30)
        statusBeschreibung = order.statusBeschreibung
        updatePaymentScheduleEntries(paymentSchedules)
    }

    /**
     * True if the given user is the contact person or one of the additional contacts.
     * @see AuftragDO.isContact
     */
    fun isContact(userId: Long?): Boolean {
        userId ?: return false
        return contactPerson?.id == userId
                || StringHelper2.splitToListOfLongValues(additionalContactUserIds).contains(userId)
    }

    fun updatePaymentScheduleEntries(paymentSchedules: Collection<PaymentScheduleDO>?) {
        paymentSchedules?.let { this.paymentScheduleEntries = it.map { PaymentScheduleInfo(it) } }
    }

    /**
     * isVollstaendigFakturiert must be calculated first.
     * @return FAKTURIERT if isVollstaendigFakturiert == true, otherwise AuftragsStatus as String.
     */
    val statusAsString: String?
        @Transient
        get() {
            return if (isVollstaendigFakturiert == true) {
                I18nHelper.getLocalizedMessage("fibu.auftrag.status.fakturiert")
            } else {
                I18nHelper.getLocalizedMessage(status.i18nKey)
            }
        }

    /**
     * The sum of all net sums of the positions of the order without positions which are rejected or replaced
     * ([AuftragsStatus.ABGELEHNT], [AuftragsStatus.ERSETZT]).
     */
    var netSum = BigDecimal.ZERO

    /**
     * The sum of all net sums of the positions (only commissioned positions) of this order. This value is 0 for lost orders.
     */
    var commissionedNetSum = BigDecimal.ZERO

    /**
     * For not lost orders the sum of all akquise sums of the positions of this order.
     */
    var akquiseSum = BigDecimal.ZERO


    @get:PropertyInfo(i18nKey = "fibu.fakturiert")
    var invoicedSum = BigDecimal.ZERO

    /**
     * Gets the sum of reached payment schedules amounts and finished positions (abgeschlossen) but not yet invoiced.
     * It's a little bit tricky because a payment schedule can be assigned to a position and a position can have a to-be-invoiced amount.
     * A payment schedule may also be unassigned to a position.
     * So, the to-be-invoiced amount might be faulty.
     * @see calculateToBeInvoicedSum
     */
    var toBeInvoicedSum = BigDecimal.ZERO

    var isVollstaendigFakturiert: Boolean = false

    /**
     * True if positions or payment schedules are marked as fully invoiced, but the remaining amount not invoiced is
     * at least [MIN_REMAINING_AMOUNT], e.g. because an invoice was cancelled afterwards. Such orders have to be checked,
     * because the remaining amount isn't shown as to be invoiced anywhere.
     * @see fehlbetrag
     */
    val vollstaendigFakturiertMitRestbetrag: Boolean
        @JsonIgnore
        get() = fehlbetrag != null

    /**
     * The amount not invoiced, although marked as fully invoiced: the sum of [getFehlbetrag] of all positions plus
     * the one of payment schedules not assigned to a position. Null if less than [MIN_REMAINING_AMOUNT].
     * @see calculateFehlbetrag
     */
    var fehlbetrag: BigDecimal? = null

    /**
     * @return The sum of person days of all positions.
     */
    var personDays = BigDecimal.ZERO

    /**
     * True for finished orders or order positions not marked as invoiced or reached payment milestones.
     * Including reached payment milestones dated in the future: use [toBeInvoicedDue] for what has to be
     * invoiced now.
     */
    var toBeInvoiced: Boolean = false

    /**
     * True if something has to be invoiced right now, regardless of any date: a finished position (or a
     * commissioned position of a finished order) not yet fully invoiced and without reached payment schedules
     * (those decide by their dates), or a reached payment schedule without a date.
     */
    var toBeInvoicedImmediately: Boolean = false

    /**
     * The earliest date of all reached payment schedules not yet invoiced, or null if there is none.
     * Payment schedules may be marked as reached early, with a date in a following month.
     */
    var nextInvoiceDate: LocalDate? = null

    /**
     * The part of [toBeInvoicedSum] due immediately (see [toBeInvoicedImmediately]). The dated rest is
     * held in [datedToBeInvoicedSchedules] and added by [toBeInvoicedSumBy] depending on the cutoff date.
     * Both are date-independent, so they may be cached.
     */
    private var toBeInvoicedImmediatelySum = BigDecimal.ZERO

    @JsonIgnore
    private var datedToBeInvoicedSchedules: List<PaymentScheduleInfo> = emptyList()

    /**
     * True if something has to be invoiced until the end of the current month.
     * @see isToBeInvoicedBy
     */
    val toBeInvoicedDue: Boolean
        @JsonIgnore
        get() = isToBeInvoicedBy(invoiceCutoff())

    /**
     * @param cutoff Reached payment schedules dated after this day aren't due yet.
     * @return true if something is to be invoiced now ([toBeInvoicedImmediately]) or reached payment schedules
     * are dated until the given cutoff. Orders loaded from a snapshot have no dates, so [toBeInvoiced] is returned.
     */
    fun isToBeInvoicedBy(cutoff: LocalDate): Boolean {
        if (snapshotDate != null) {
            return toBeInvoiced
        }
        return toBeInvoiced && (toBeInvoicedImmediately || nextInvoiceDate?.let { !it.isAfter(cutoff) } == true)
    }

    /**
     * @param cutoff Reached payment schedules dated after this day are to be invoiced in following months.
     * @return true if a reached payment schedule not yet invoiced is dated after the given cutoff, also one of a
     * finished position. An order may also be [isToBeInvoicedBy] the same
     * cutoff, if other amounts are due already. False for orders loaded from a snapshot, which have no dates.
     */
    fun isToBeInvoicedAfter(cutoff: LocalDate): Boolean {
        if (snapshotDate != null) {
            return false
        }
        return toBeInvoiced && datedToBeInvoicedSchedules.any { it.scheduleDate!!.isAfter(cutoff) }
    }

    /**
     * Like [toBeInvoicedSum], but without reached payment schedules dated after the given cutoff.
     */
    fun toBeInvoicedSumBy(cutoff: LocalDate): BigDecimal {
        if (snapshotDate != null) {
            return toBeInvoicedSum
        }
        return toBeInvoicedImmediatelySum + datedToBeInvoicedSchedules
            .filter { !it.scheduleDate!!.isAfter(cutoff) }
            .sumOf { it.amount ?: BigDecimal.ZERO }
    }

    /**
     * @return true if the given position is to be invoiced until the given cutoff: it has a reached payment schedule
     * dated until the cutoff (or undated), or, if it has no reached payment schedule, it is finished (see
     * [OrderPositionInfo.toBeInvoicedByStatus]). Reached payment schedules of a finished position decide by their dates.
     */
    fun isPositionToBeInvoicedBy(pos: OrderPositionInfo, cutoff: LocalDate): Boolean {
        if (!pos.toBeInvoiced) {
            return false
        }
        val schedules = paymentScheduleEntries?.filter { it.positionNumber == pos.number && it.toBeInvoiced }
        if (schedules.isNullOrEmpty()) {
            return pos.toBeInvoicedByStatus
        }
        return schedules.any { it.scheduleDate?.isAfter(cutoff) != true }
    }

    var notYetInvoicedSum = BigDecimal.ZERO

    var positionAbgeschlossenUndNichtVollstaendigFakturiert: Boolean = false

    var paymentSchedulesReached: Boolean = false

    /**
     * The amount not invoiced of the given position, although it (or its payment schedules) is marked as fully
     * invoiced, or null if there is none of at least [MIN_REMAINING_AMOUNT].
     * @see vollstaendigFakturiertMitRestbetrag
     */
    fun getFehlbetrag(pos: OrderPositionInfo): BigDecimal? = calculateFehlbetrag(pos, paymentScheduleEntries)

    /**
     * The period of performance the order actually spans, over all of its positions: the earliest begin and the
     * latest end each position effectively has.
     *
     * A position of type [PeriodOfPerformanceType.OWN] carries its own two dates, every other one refers to the
     * order's - the same rule [ForecastUtils.getStartLeistungszeitraum] applies, spelled out here because that one
     * substitutes *today* for a date that is not set. Today is the right answer for a forecast, which has to
     * distribute the net sum over some months; it is the wrong one for a form or a chart, where it would show a period
     * the user never entered.
     *
     * Deleted positions don't count, and an order without any position is its own period.
     */
    fun effectivePeriodOfPerformance(): Pair<LocalDate?, LocalDate?> {
        val positions = infoPositions?.filter { !it.deleted }
        if (positions.isNullOrEmpty()) {
            return periodOfPerformanceBegin to periodOfPerformanceEnd
        }
        return positions.mapNotNull { positionPeriodBegin(it) }.minOrNull() to
                positions.mapNotNull { positionPeriodEnd(it) }.maxOrNull()
    }

    /** The begin of the position's own period of performance, or the order's for a position without one. */
    fun positionPeriodBegin(pos: OrderPositionInfo): LocalDate? =
        if (pos.periodOfPerformanceType == PeriodOfPerformanceType.OWN) pos.periodOfPerformanceBegin else periodOfPerformanceBegin

    /** The end of the position's own period of performance, or the order's for a position without one. */
    fun positionPeriodEnd(pos: OrderPositionInfo): LocalDate? =
        if (pos.periodOfPerformanceType == PeriodOfPerformanceType.OWN) pos.periodOfPerformanceEnd else periodOfPerformanceEnd

    fun getInfoPosition(id: Long?): OrderPositionInfo? {
        id ?: return null
        return infoPositions?.find { it.id == id }
    }

    /** Use this method to calculate all fields of this order info without using the cached order info. */
    fun calculateAll(order: AuftragDO) {
        updateFields(order, order.paymentSchedules) // Update order info fields from given order.
        val posInfos = order.positionen?.map { OrderPositionInfo(it, order.info) }
        calculateAll(order, posInfos, order.paymentSchedules)
    }

    /**
     * For list of orders you should select positions and payment schedules in one query to avoid N+1 problem.
     * @param positionInfos The positions of the order.
     * @param paymentScheduleEntries The payment schedules of the order. If not given, the schedules of the order will be lazy loaded (if order is attached).
     */
    fun calculateAll(
        order: AuftragDO,
        positionInfos: Collection<OrderPositionInfo>?,
        paymentScheduleDOEntries: Collection<PaymentScheduleDO>?,
    ) {
        updateFields(order, paymentScheduleDOEntries)
        positionInfos?.forEach { it.recalculateAll(this, snapshotDate) }
        netSum = positionInfos?.sumOf { it.netSum } ?: BigDecimal.ZERO
        commissionedNetSum = if (status.orderState != AuftragsOrderState.LOST) {
            positionInfos?.sumOf { it.commissionedNetSum } ?: BigDecimal.ZERO
        } else {
            BigDecimal.ZERO
        }
        akquiseSum = if (status.orderState != AuftragsOrderState.LOST) {
            positionInfos?.sumOf { it.akquiseSum } ?: BigDecimal.ZERO
        } else {
            BigDecimal.ZERO
        }
        personDays = calculatePersonDays(positionInfos)
        calculateInvoicedSum(positionInfos)
    }

    fun calculateInvoicedSum(positionInfos: Collection<OrderPositionInfo>?) {
        invoicedSum = positionInfos?.sumOf { it.invoicedSum } ?: BigDecimal.ZERO
        positionAbgeschlossenUndNichtVollstaendigFakturiert = positionInfos?.any { it.toBeInvoiced } == true
        toBeInvoicedSum = calculateToBeInvoicedSum(positionInfos, paymentScheduleEntries)
        notYetInvoicedSum = positionInfos?.sumOf { it.notYetInvoiced } ?: BigDecimal.ZERO
        if (notYetInvoicedSum < BigDecimal.ZERO) {
            notYetInvoicedSum = BigDecimal.ZERO
        }
        isVollstaendigFakturiert = calculateIsVollstaendigFakturiert(this, positionInfos, paymentScheduleEntries)
        fehlbetrag = calculateFehlbetrag(this, positionInfos, paymentScheduleEntries)
        paymentSchedulesReached = paymentScheduleEntries?.any { it.toBeInvoiced } ?: false
        toBeInvoiced = false
        if (paymentSchedulesReached) {
            log.debug { "Payment schedules reached for order: $id" }
            toBeInvoiced = true
        } else {
            if (status == AuftragsStatus.ABGESCHLOSSEN || positionInfos?.any { it.status == AuftragsStatus.ABGESCHLOSSEN } == true) {
                toBeInvoiced = (positionInfos?.any { it.toBeInvoiced } == true)
                if (toBeInvoiced) {
                    log.debug { "Finished order and/or positions and to be invoiced: $id" }
                }
            }
        }
        calculateInvoiceDates(positionInfos)
        updateFieldsIfDeleted()
    }

    /**
     * Splits the to-be-invoiced amounts into the immediately due ones and the dated payment schedules, the
     * same way [calculateToBeInvoicedSum] sums them. Reached payment schedules decide by their dates, also those of
     * a finished position; a finished position without reached payment schedule is due immediately.
     */
    private fun calculateInvoiceDates(positionInfos: Collection<OrderPositionInfo>?) {
        val reachedSchedules = paymentScheduleEntries?.filter { it.toBeInvoiced } ?: emptyList()
        val posWithPaymentReached = reachedSchedules.map { it.positionNumber }.toSet()
        val finishedWithoutSchedule =
            positionInfos?.filter { it.toBeInvoicedByStatus && !posWithPaymentReached.contains(it.number) }
                ?: emptyList()
        val (immediate, dated) = reachedSchedules.partition { it.scheduleDate == null }
        toBeInvoicedImmediately = toBeInvoiced && (finishedWithoutSchedule.isNotEmpty() || immediate.isNotEmpty())
        nextInvoiceDate = if (toBeInvoiced) reachedSchedules.mapNotNull { it.scheduleDate }.minOrNull() else null
        datedToBeInvoicedSchedules = dated
        toBeInvoicedImmediatelySum = immediate.sumOf { it.amount ?: BigDecimal.ZERO } +
                (positionInfos?.filter { !posWithPaymentReached.contains(it.number) }?.sumOf { it.toBeInvoicedSum }
                    ?: BigDecimal.ZERO)
    }

    private fun updateFieldsIfDeleted() {
        if (deleted) {
            toBeInvoiced = false
            netSum = BigDecimal.ZERO
            commissionedNetSum = BigDecimal.ZERO
            akquiseSum = BigDecimal.ZERO
            toBeInvoicedSum = BigDecimal.ZERO
            toBeInvoicedImmediately = false
            nextInvoiceDate = null
            toBeInvoicedImmediatelySum = BigDecimal.ZERO
            datedToBeInvoicedSchedules = emptyList()
            positionAbgeschlossenUndNichtVollstaendigFakturiert = false
            fehlbetrag = null
            notYetInvoicedSum = BigDecimal.ZERO
            paymentSchedulesReached = false
        }
    }

    companion object {
        /**
         * Minimum amount not invoiced of positions or payment schedules marked as fully invoiced, from which on the
         * order is marked as [vollstaendigFakturiertMitRestbetrag]. Smaller remaining amounts (e.g. roundings) are
         * ignored.
         */
        val MIN_REMAINING_AMOUNT: BigDecimal = BigDecimal.ONE

        /**
         * The cutoff for due payment schedules: the last day of the current month, because invoicing is done
         * monthly.
         */
        fun invoiceCutoff(): LocalDate = PFDay.now().endOfMonth.localDate

        /**
         * Sums all to be invoiced amounts of the positions and payment schedules.
         * It's a little bit tricky because a payment schedule can be assigned to a position and a position can have a to-be-invoiced amount.
         * A payment schedule may also be unassigned to a position.
         * The to-be-invoiced amount of a position will only be added, if not already reached by a payment schedule assigned to this position.
         */
        private fun calculateToBeInvoicedSum(
            positions: Collection<OrderPositionInfo>?,
            paymentSchedules: Collection<PaymentScheduleInfo>?
        ): BigDecimal {
            var sum = BigDecimal.ZERO
            val posWithPaymentReached = mutableSetOf<Short?>()
            paymentSchedules?.filter { it.toBeInvoiced }?.forEach { schedule ->
                schedule.amount?.let { amount ->
                    posWithPaymentReached.add(schedule.positionNumber)
                    sum += amount
                }
            }
            sum += positions?.filter { !posWithPaymentReached.contains(it.number) }?.sumOf { it.toBeInvoicedSum }
                ?: BigDecimal.ZERO
            return sum
        }

        /**
         * Checks if the order is fully invoiced. An order is fully invoiced if all positions are fully invoiced and all
         * payment schedules are fully invoiced.
         * @param orderInfo The order to check.
         * @param positions The positions of the order.
         * @param paymentSchedules The payment schedules of the order.
         */
        private fun calculateIsVollstaendigFakturiert(
            orderInfo: OrderInfo,
            positions: Collection<OrderPositionInfo>?,
            paymentSchedules: Collection<PaymentScheduleInfo>?
        ): Boolean {
            if (orderInfo.status != AuftragsStatus.ABGESCHLOSSEN) {
                // Only finished orders can be fully invoiced.
                return false
            }
            if (positions?.any { !it.vollstaendigFakturiert && !it.deleted && it.status.orderState != AuftragsOrderState.LOST } == true) {
                // Only fully invoiced positions can be fully invoiced.
                return false
            }
            if (paymentSchedules?.any { it.valid && !it.vollstaendigFakturiert } == true) {
                // Only fully invoiced payment schedules can be fully invoiced.
                return false
            }
            return true
        }

        /**
         * Invoices are assigned to positions, not to payment schedules. So the payment schedules marked as fully
         * invoiced are compared with the invoiced sum of their position, and unassigned ones with the invoiced sum of
         * the whole order.
         * @see fehlbetrag
         */
        private fun calculateFehlbetrag(
            orderInfo: OrderInfo,
            positions: Collection<OrderPositionInfo>?,
            paymentSchedules: Collection<PaymentScheduleInfo>?
        ): BigDecimal? {
            var sum = positions?.mapNotNull { calculateFehlbetrag(it, paymentSchedules) }?.sumOf { it }
                ?: BigDecimal.ZERO
            val unassignedSum = paymentSchedules
                ?.filter { it.positionNumber == null && it.valid && it.vollstaendigFakturiert }
                ?.sumOf { it.amount!! } ?: BigDecimal.ZERO
            val unassignedFehlbetrag = unassignedSum - orderInfo.invoicedSum
            if (unassignedFehlbetrag >= MIN_REMAINING_AMOUNT) {
                sum += unassignedFehlbetrag
            }
            return if (sum >= MIN_REMAINING_AMOUNT) sum else null
        }

        /**
         * @return The amount not invoiced of the given position, if it is marked as fully invoiced or its payment
         * schedules marked as fully invoiced sum up to more than invoiced, and if at least [MIN_REMAINING_AMOUNT].
         * Otherwise, null.
         */
        private fun calculateFehlbetrag(
            pos: OrderPositionInfo,
            paymentSchedules: Collection<PaymentScheduleInfo>?,
        ): BigDecimal? {
            if (pos.deleted) {
                return null
            }
            val positionFehlbetrag = if (pos.vollstaendigFakturiertMitRestbetrag) {
                pos.netSum - pos.invoicedSum
            } else {
                BigDecimal.ZERO
            }
            val scheduleFehlbetrag = paymentSchedules
                ?.filter { it.positionNumber == pos.number && it.valid && it.vollstaendigFakturiert }
                ?.sumOf { it.amount!! }
                ?.minus(pos.invoicedSum) ?: BigDecimal.ZERO
            val fehlbetrag = positionFehlbetrag.max(scheduleFehlbetrag)
            return if (fehlbetrag >= MIN_REMAINING_AMOUNT) fehlbetrag else null
        }

        private fun calculatePersonDays(positions: Collection<OrderPositionInfo>?): BigDecimal {
            var result = BigDecimal.ZERO
            // Deleted positions count nothing, as for every other sum (OrderPositionInfo
            // .updateFieldsIfDeleted). Only a caller that builds the infos itself sees such a position at
            // all — AuftragsCache holds the non-deleted ones — but the edit form does: it keeps a
            // soft-deleted row in the posted collection, because leaving it out would remove it
            // physically.
            positions?.filter { it.personDays != null && !it.deleted }?.forEach { pos ->
                if (pos.status != AuftragsStatus.ABGELEHNT && pos.status != AuftragsStatus.ERSETZT) {
                    result += pos.personDays!!
                }
            }
            return result
        }
    }
}
