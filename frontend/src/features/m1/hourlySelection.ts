export function slotTone(available: boolean, free: number, total: number) {
  if (!available || total <= 0) return "grey";
  if (free <= 0) return "red";
  const occupied = (total - free) / total;
  if (occupied >= 0.8) return "orange";
  if (occupied >= 0.5) return "yellow";
  return "green";
}
