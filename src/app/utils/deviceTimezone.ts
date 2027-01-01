/** This device's IANA zone ("Asia/Seoul"); undefined when the runtime cannot name one. */
export function deviceTimezone(): string | undefined {
  return Intl.DateTimeFormat().resolvedOptions().timeZone || undefined;
}
