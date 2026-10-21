// Only currently registered protected destinations may be restored after login.
export function safeDestination(value: unknown): string {
  return typeof value === "string" && value === "/app" ? value : "/app";
}
