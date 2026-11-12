// Validate calendar dates without interpreting them in the sidecar's time zone.
export function validJournalDate(value) {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const parsed = new Date(`${value}T00:00:00Z`);
  return !Number.isNaN(parsed.getTime()) && parsed.toISOString().slice(0, 10) === value;
}

// Omitted dates preserve older clients' connector configuration and fallback.
export function appendJob(connector, texts, date) {
  return { ...connector, texts, ...(date === undefined ? {} : { date }) };
}
