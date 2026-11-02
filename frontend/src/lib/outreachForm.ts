/** A datetime-local value in Singapore time, and back to an instant, without using the host's time zone. */
export const sgtInput = (instant = new Date().toISOString()) => new Date(Date.parse(instant) + 8 * 3600000).toISOString().slice(0, 16);
export const sgtInstant = (input: string) => (input ? new Date(`${input}:00+08:00`).toISOString() : undefined);
