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

import org.projectforge.business.fibu.AuftragDO
import org.projectforge.business.fibu.AuftragForecastType
import org.projectforge.business.fibu.AuftragsPositionsArt
import org.projectforge.business.fibu.AuftragsPositionsPaymentType
import org.projectforge.business.fibu.AuftragsStatus
import org.projectforge.business.fibu.ForecastPeriodSums
import java.math.BigDecimal
import java.time.LocalDate

/**
 * An order as it was on a past day (see [OrderSnapshotList]), read only. It holds what the order book snapshot holds:
 * the head of the order, its positions with their sums, the payment schedules and the forecast of that day. No
 * description, contacts, attachments or comments: the snapshot doesn't know them.
 */
class OrderSnapshotView(
    /** The day the user asked for. */
    val requestedDate: LocalDate,
    /** The day of the snapshot shown: the newest one on or before [requestedDate]. */
    val snapshotDate: LocalDate,
    val id: Long?,
    val nummer: Int?,
    val titel: String?,
    val status: AuftragsStatus?,
    val customer: String?,
    val project: String?,
    val angebotsDatum: LocalDate?,
    val periodOfPerformanceBegin: LocalDate?,
    val periodOfPerformanceEnd: LocalDate?,
    val probabilityOfOccurrence: Int?,
    val forecastType: AuftragForecastType?,
    val netSum: BigDecimal,
    val commissionedNetSum: BigDecimal,
    val invoicedSum: BigDecimal,
    val notYetInvoicedSum: BigDecimal,
    val positions: List<Position>,
    val paymentSchedules: List<PaymentSchedule>,
) {
    class Position(
        val number: Short?,
        val titel: String?,
        val status: AuftragsStatus?,
        val art: AuftragsPositionsArt?,
        val paymentType: AuftragsPositionsPaymentType?,
        val netSum: BigDecimal,
        val invoicedSum: BigDecimal,
        /** Not yet invoiced of the position's net sum, as the order's [notYetInvoicedSum] sums it. */
        val notYetInvoicedSum: BigDecimal,
        val vollstaendigFakturiert: Boolean,
        val periodOfPerformanceBegin: LocalDate?,
        val periodOfPerformanceEnd: LocalDate?,
        /** What the forecast of that day expected to be invoiced, per month. */
        val forecast: List<ForecastMonth>,
    )

    class ForecastMonth(val month: LocalDate, val toBeInvoicedSum: BigDecimal)

    class PaymentSchedule(
        val number: Short,
        val positionNumber: Short?,
        val scheduleDate: LocalDate?,
        val amount: BigDecimal?,
        val comment: String?,
        val reached: Boolean,
        val vollstaendigFakturiert: Boolean,
    )

    companion object {
        /** @param order An order restored from the snapshot of [snapshotDate], see [OrderSnapshotList.orders]. */
        fun from(
            order: AuftragDO,
            requestedDate: LocalDate,
            snapshotDate: LocalDate,
            forecastPeriodSums: ForecastPeriodSums,
        ): OrderSnapshotView {
            val info = order.info
            val positions = info.infoPositions?.filter { !it.deleted }?.sortedBy { it.number }?.map { pos ->
                Position(
                    number = pos.number,
                    titel = pos.titel,
                    status = pos.status,
                    art = pos.art,
                    paymentType = pos.paymentType,
                    netSum = pos.netSum,
                    invoicedSum = pos.invoicedSum,
                    notYetInvoicedSum = pos.notYetInvoiced,
                    vollstaendigFakturiert = pos.vollstaendigFakturiert,
                    periodOfPerformanceBegin = pos.periodOfPerformanceBegin,
                    periodOfPerformanceEnd = pos.periodOfPerformanceEnd,
                    forecast = forecastOf(info, pos, forecastPeriodSums),
                )
            } ?: emptyList()
            return OrderSnapshotView(
                requestedDate = requestedDate,
                snapshotDate = snapshotDate,
                id = order.id,
                nummer = order.nummer,
                titel = order.titel,
                status = order.status,
                customer = order.kunde?.displayName ?: order.kundeText,
                project = order.projekt?.displayName,
                angebotsDatum = order.angebotsDatum,
                periodOfPerformanceBegin = order.periodOfPerformanceBegin,
                periodOfPerformanceEnd = order.periodOfPerformanceEnd,
                probabilityOfOccurrence = order.probabilityOfOccurrence,
                forecastType = order.forecastType,
                netSum = info.netSum,
                commissionedNetSum = info.commissionedNetSum,
                invoicedSum = info.invoicedSum,
                notYetInvoicedSum = info.notYetInvoicedSum,
                positions = positions,
                paymentSchedules = info.paymentScheduleEntries?.filter { it.valid }?.sortedBy { it.number }?.map {
                    PaymentSchedule(
                        number = it.number,
                        positionNumber = it.positionNumber,
                        scheduleDate = it.scheduleDate,
                        amount = it.amount,
                        comment = it.comment,
                        reached = it.reached,
                        vollstaendigFakturiert = it.vollstaendigFakturiert,
                    )
                } ?: emptyList(),
            )
        }

        private fun forecastOf(
            info: org.projectforge.business.fibu.OrderInfo,
            pos: org.projectforge.business.fibu.OrderPositionInfo,
            forecastPeriodSums: ForecastPeriodSums,
        ): List<ForecastMonth> {
            return try {
                forecastPeriodSums.calculate(info, pos).months
                    .filter { it.toBeInvoicedSum.signum() != 0 }
                    .map { ForecastMonth(it.date.localDate, it.toBeInvoicedSum) }
            } catch (ex: Exception) {
                emptyList() // The forecast is an addition: the snapshot is shown without it rather than not at all.
            }
        }
    }
}
