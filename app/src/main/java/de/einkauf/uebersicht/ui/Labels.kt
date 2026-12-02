package de.einkauf.uebersicht.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import de.einkauf.uebersicht.R
import de.einkauf.uebersicht.data.db.*
import de.einkauf.uebersicht.domain.OrderSort

@Composable fun OrderStatus.label() = stringResource(when (this) {
    OrderStatus.UNKNOWN -> R.string.os_unknown; OrderStatus.ORDERED -> R.string.os_ordered; OrderStatus.CONFIRMED -> R.string.os_confirmed
    OrderStatus.SHIPPED -> R.string.os_shipped; OrderStatus.DELIVERED -> R.string.os_delivered; OrderStatus.CANCELLED -> R.string.os_cancelled; OrderStatus.RETURNED -> R.string.os_returned })
fun OrderStatus.color(): Color = when (this) {
    OrderStatus.DELIVERED -> StatusColors.ok; OrderStatus.CANCELLED -> StatusColors.bad; OrderStatus.RETURNED -> StatusColors.warn
    OrderStatus.SHIPPED -> StatusColors.info; else -> StatusColors.neutral }
fun OrderStatus.icon(): ImageVector = when (this) {
    OrderStatus.DELIVERED -> Icons.Filled.CheckCircle; OrderStatus.CANCELLED -> Icons.Filled.Cancel; OrderStatus.RETURNED -> Icons.Filled.AssignmentReturn
    OrderStatus.SHIPPED -> Icons.Filled.LocalShipping; OrderStatus.CONFIRMED -> Icons.Filled.Check; OrderStatus.ORDERED -> Icons.Filled.ShoppingCart; else -> Icons.Filled.HelpOutline }

@Composable fun PaymentState.label() = stringResource(when (this) {
    PaymentState.UNKNOWN -> R.string.pst_unknown; PaymentState.OPEN -> R.string.pst_open; PaymentState.PARTIAL -> R.string.pst_partial
    PaymentState.PAID -> R.string.pst_paid; PaymentState.REFUNDED -> R.string.pst_refunded })
fun PaymentState.color(): Color = when (this) { PaymentState.PAID -> StatusColors.ok; PaymentState.OPEN -> StatusColors.warn; PaymentState.PARTIAL -> StatusColors.warn; PaymentState.REFUNDED -> StatusColors.info; else -> StatusColors.neutral }
fun PaymentState.icon(): ImageVector = when (this) { PaymentState.PAID -> Icons.Filled.Payments; PaymentState.OPEN -> Icons.Filled.Schedule; PaymentState.PARTIAL -> Icons.Filled.Timelapse; PaymentState.REFUNDED -> Icons.Filled.Replay; else -> Icons.Filled.HelpOutline }

@Composable fun DeliveryState.label() = stringResource(when (this) {
    DeliveryState.NONE -> R.string.ds_none; DeliveryState.IN_TRANSIT -> R.string.ds_in_transit; DeliveryState.PARTIAL -> R.string.ds_partial; DeliveryState.DELIVERED -> R.string.ds_delivered })
fun DeliveryState.color(): Color = when (this) { DeliveryState.DELIVERED -> StatusColors.ok; DeliveryState.IN_TRANSIT, DeliveryState.PARTIAL -> StatusColors.info; else -> StatusColors.neutral }
fun DeliveryState.icon(): ImageVector = when (this) { DeliveryState.DELIVERED -> Icons.Filled.Inventory2; DeliveryState.IN_TRANSIT -> Icons.Filled.LocalShipping; DeliveryState.PARTIAL -> Icons.Filled.CallSplit; else -> Icons.Filled.Remove }

@Composable fun ItemStatus.label() = stringResource(when (this) {
    ItemStatus.ORDERED -> R.string.ist_ordered; ItemStatus.SHIPPED -> R.string.ist_shipped; ItemStatus.DELIVERED -> R.string.ist_delivered; ItemStatus.RETURNED -> R.string.ist_returned; ItemStatus.CANCELLED -> R.string.ist_cancelled })
fun ItemStatus.color(): Color = when (this) { ItemStatus.DELIVERED -> StatusColors.ok; ItemStatus.CANCELLED -> StatusColors.bad; ItemStatus.RETURNED -> StatusColors.warn; ItemStatus.SHIPPED -> StatusColors.info; else -> StatusColors.neutral }

@Composable fun ParcelStatus.label() = stringResource(de.einkauf.uebersicht.work.Notifier.parcelStatusRes(this))
fun ParcelStatus.color(): Color = when (this) {
    ParcelStatus.DELIVERED -> StatusColors.ok; ParcelStatus.EXCEPTION -> StatusColors.bad; ParcelStatus.RETURNED -> StatusColors.warn
    ParcelStatus.IN_TRANSIT, ParcelStatus.OUT_FOR_DELIVERY -> StatusColors.info; else -> StatusColors.neutral }
fun ParcelStatus.icon(): ImageVector = when (this) {
    ParcelStatus.DELIVERED -> Icons.Filled.Inventory2; ParcelStatus.EXCEPTION -> Icons.Filled.ErrorOutline; ParcelStatus.RETURNED -> Icons.Filled.AssignmentReturn
    ParcelStatus.OUT_FOR_DELIVERY -> Icons.Filled.DeliveryDining; ParcelStatus.IN_TRANSIT -> Icons.Filled.LocalShipping; ParcelStatus.INFO_RECEIVED -> Icons.Filled.Description; else -> Icons.Filled.HelpOutline }

@Composable fun PaymentKind.label() = stringResource(when (this) { PaymentKind.INVOICE -> R.string.pk_invoice; PaymentKind.INSTALLMENT -> R.string.pk_installment; PaymentKind.DIRECT -> R.string.pk_direct; PaymentKind.OTHER -> R.string.pk_other })
@Composable fun PaymentStatus.label(overdue: Boolean = false) = stringResource(if (overdue) R.string.pys_overdue else when (this) { PaymentStatus.OPEN -> R.string.pys_open; PaymentStatus.PAID -> R.string.pys_paid; PaymentStatus.CANCELLED -> R.string.pys_cancelled })
fun PaymentStatus.color(overdue: Boolean = false): Color = if (overdue) StatusColors.bad else when (this) { PaymentStatus.PAID -> StatusColors.ok; PaymentStatus.OPEN -> StatusColors.warn; else -> StatusColors.neutral }
fun PaymentStatus.icon(overdue: Boolean = false): ImageVector = if (overdue) Icons.Filled.Warning else when (this) { PaymentStatus.PAID -> Icons.Filled.CheckCircle; PaymentStatus.OPEN -> Icons.Filled.Schedule; else -> Icons.Filled.Cancel }

@Composable fun RefundStatus.label() = stringResource(when (this) { RefundStatus.EXPECTED -> R.string.rfs_expected; RefundStatus.RECEIVED -> R.string.rfs_received })
fun RefundStatus.color(): Color = if (this == RefundStatus.RECEIVED) StatusColors.ok else StatusColors.warn

@Composable fun ReturnStatus.label() = stringResource(when (this) {
    ReturnStatus.PLANNED -> R.string.rs_planned; ReturnStatus.REQUESTED -> R.string.rs_requested; ReturnStatus.SHIPPED -> R.string.rs_shipped
    ReturnStatus.RECEIVED_BY_SHOP -> R.string.rs_received_by_shop; ReturnStatus.REFUNDED -> R.string.rs_refunded; ReturnStatus.REJECTED -> R.string.rs_rejected; ReturnStatus.CANCELLED -> R.string.rs_cancelled })
fun ReturnStatus.color(): Color = when (this) { ReturnStatus.REFUNDED -> StatusColors.ok; ReturnStatus.REJECTED -> StatusColors.bad; ReturnStatus.CANCELLED -> StatusColors.neutral; ReturnStatus.PLANNED -> StatusColors.warn; else -> StatusColors.info }

@Composable fun DocumentType.label() = stringResource(when (this) {
    DocumentType.INVOICE -> R.string.dt_invoice; DocumentType.ORDER_CONFIRMATION -> R.string.dt_order_confirmation; DocumentType.SHIPPING_CONFIRMATION -> R.string.dt_shipping_confirmation
    DocumentType.RETURN_RECEIPT -> R.string.dt_return_receipt; DocumentType.PAYMENT_PROOF -> R.string.dt_payment_proof; DocumentType.OTHER -> R.string.dt_other })
@Composable fun OcrStatus.label() = stringResource(when (this) { OcrStatus.NONE -> R.string.ocr_none; OcrStatus.DONE -> R.string.ocr_done; OcrStatus.UNCERTAIN -> R.string.ocr_uncertain; OcrStatus.CONFIRMED -> R.string.ocr_confirmed; OcrStatus.FAILED -> R.string.ocr_failed })
fun OcrStatus.color(): Color = when (this) { OcrStatus.DONE, OcrStatus.CONFIRMED -> StatusColors.ok; OcrStatus.UNCERTAIN -> StatusColors.warn; OcrStatus.FAILED -> StatusColors.bad; else -> StatusColors.neutral }
@Composable fun AssignStatus.label() = stringResource(when (this) { AssignStatus.UNASSIGNED -> R.string.as_unassigned; AssignStatus.AUTO -> R.string.as_auto; AssignStatus.SUGGESTED -> R.string.as_suggested; AssignStatus.MANUAL -> R.string.as_manual })

@Composable fun OrderSort.label() = stringResource(when (this) {
    OrderSort.DATE_DESC -> R.string.sort_date_desc; OrderSort.DATE_ASC -> R.string.sort_date_asc; OrderSort.TOTAL_DESC -> R.string.sort_total_desc
    OrderSort.TOTAL_ASC -> R.string.sort_total_asc; OrderSort.SHOP -> R.string.sort_shop; OrderSort.NUMBER -> R.string.sort_number })
