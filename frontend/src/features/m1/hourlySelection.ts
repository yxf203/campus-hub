export interface HourSlot {
  hour: number;
  selectable: boolean;
}

export interface HourSelection {
  roomCode: string;
  start: number;
  end: number;
}

export function slotTone(available: boolean, free: number, total: number) {
  if (!available || total <= 0) return "grey";
  if (free <= 0) return "red";
  const occupied = (total - free) / total;
  if (occupied >= 0.8) return "orange";
  if (occupied >= 0.5) return "yellow";
  return "green";
}

export function chooseHour(
  current: HourSelection | null,
  roomCode: string,
  hour: number,
  slots: HourSlot[],
  maximumHours: number,
): { selection: HourSelection | null; error: string } {
  const clicked = slots.find((slot) => slot.hour === hour);
  if (!clicked?.selectable)
    return { selection: current, error: "该时段不可预约" };
  if (!current || current.roomCode !== roomCode) {
    return { selection: { roomCode, start: hour, end: hour + 1 }, error: "" };
  }
  if (hour >= current.start && hour < current.end) {
    return { selection: { roomCode, start: hour, end: hour + 1 }, error: "" };
  }
  const start = Math.min(current.start, hour);
  const end = Math.max(current.end, hour + 1);
  if (end - start > maximumHours) {
    return {
      selection: current,
      error: `连续预约不能超过 ${maximumHours} 小时`,
    };
  }
  for (let index = start; index < end; index++) {
    if (!slots.some((slot) => slot.hour === index && slot.selectable)) {
      return {
        selection: current,
        error: `${String(index).padStart(2, "0")}:00 时段不可预约`,
      };
    }
  }
  return { selection: { roomCode, start, end }, error: "" };
}
