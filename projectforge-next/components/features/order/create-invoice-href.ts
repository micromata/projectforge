/**
 * The url of a new invoice built from an order (`OutgoingInvoiceEntityRest.newBaseDTO`): of all its open
 * positions, or of the one given. An app route, without the basePath, which next/link adds.
 */
export function createInvoiceHref(orderId: number, positionId?: number | null) {
  const params = new URLSearchParams({ order: String(orderId) });
  if (positionId != null) params.set("orderPosition", String(positionId));
  return `/invoice/new?${params}`;
}
