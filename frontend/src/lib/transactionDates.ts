/**
 * The From and To date pickers name whole days in Singapore time, the time the transaction list shows. The API
 * takes instants and includes both ends, so From is the start of its day and To the last millisecond of its day:
 * 3 Oct to 3 Oct is all of 3 October.
 */
export function occurredRange(from: string, to: string): { from?: string; to?: string } {
  return {
    from: from ? new Date(`${from}T00:00:00.000+08:00`).toISOString() : undefined,
    to: to ? new Date(`${to}T23:59:59.999+08:00`).toISOString() : undefined,
  };
}
