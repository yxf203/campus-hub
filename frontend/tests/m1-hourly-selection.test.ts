import { describe, expect, it } from "vitest";
import { slotTone } from "../src/features/m1/hourlySelection";
import { chooseHour } from "../src/shared/hourSelection";
describe("M1 hourly seat selection", () => {
  it("uses the occupancy thresholds with unavailable hours taking priority", () => {
    expect(slotTone(true, 7, 12)).toBe("green");
    expect(slotTone(true, 6, 12)).toBe("yellow");
    expect(slotTone(true, 2, 12)).toBe("orange");
    expect(slotTone(true, 0, 12)).toBe("red");
    expect(slotTone(false, 7, 12)).toBe("grey");
  });

  it("selects a continuous window and starts over when changing rooms", () => {
    const slots = [13, 14, 15].map((hour) => ({ hour, selectable: true }));
    const first = chooseHour(null, "JA101", 13, slots, 4);
    expect(first.selection).toEqual({ roomCode: "JA101", start: 13, end: 14 });
    const extended = chooseHour(first.selection, "JA101", 15, slots, 4);
    expect(extended.selection).toEqual({
      roomCode: "JA101",
      start: 13,
      end: 16,
    });
    const changedRoom = chooseHour(extended.selection, "JB101", 14, slots, 4);
    expect(changedRoom.selection).toEqual({
      roomCode: "JB101",
      start: 14,
      end: 15,
    });
  });

  it("does not cross a blocked hour or exceed the configured duration", () => {
    const slots = [
      { hour: 13, selectable: true },
      { hour: 14, selectable: false },
      { hour: 15, selectable: true },
    ];
    const selection = { roomCode: "JA101", start: 13, end: 14 };
    const blocked = chooseHour(selection, "JA101", 15, slots, 4);
    expect(blocked.selection).toEqual(selection);
    expect(blocked.error).toContain("14:00");
    const tooLong = chooseHour(
      selection,
      "JA101",
      15,
      slots.map((s) => ({ ...s, selectable: true })),
      2,
    );
    expect(tooLong.selection).toEqual(selection);
    expect(tooLong.error).toContain("2 小时");
  });

  it("toggles the only hour off and clears a split range", () => {
    const slots = [13, 14, 15].map((hour) => ({ hour, selectable: true }));
    const first = chooseHour(null, "JA101", 13, slots, 4);
    expect(chooseHour(first.selection, "JA101", 13, slots, 4)).toEqual({
      selection: null,
      error: "",
    });
    const range = chooseHour(first.selection, "JA101", 15, slots, 4);
    expect(
      chooseHour(range.selection, "JA101", 14, slots, 4).selection,
    ).toBeNull();
  });

  it("trims either end of a continuous window even when selected in reverse", () => {
    const slots = [13, 14, 15].map((hour) => ({ hour, selectable: true }));
    const last = chooseHour(null, "JA101", 15, slots, 4);
    const range = chooseHour(last.selection, "JA101", 13, slots, 4);
    const left = chooseHour(range.selection, "JA101", 13, slots, 4);
    expect(left.selection).toEqual({ roomCode: "JA101", start: 14, end: 16 });
    const right = chooseHour(left.selection, "JA101", 15, slots, 4);
    expect(right.selection).toEqual({ roomCode: "JA101", start: 14, end: 15 });
    expect(
      chooseHour(right.selection, "JA101", 14, slots, 4).selection,
    ).toBeNull();
  });
});
