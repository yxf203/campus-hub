export interface HourSlot {
  hour: number;
  selectable: boolean;
}

export interface HourSelection {
  roomCode: string;
  start: number;
  end: number;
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
    // Removing a middle hour would split a booking into two separate windows.
    if (
      current.end - current.start === 1 ||
      (hour > current.start && hour < current.end - 1)
    ) {
      return { selection: null, error: "" };
    }
    return {
      selection:
        hour === current.start
          ? { ...current, start: hour + 1 }
          : { ...current, end: hour },
      error: "",
    };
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
