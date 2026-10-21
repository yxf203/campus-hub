import { describe, it, expect } from "vitest";
import { safeDestination } from "../src/app/redirect";
describe("post-login destination", () => {
  it("only accepts registered protected destinations", () => {
    for (const value of [
      "https://evil.example",
      "//evil.example",
      "/app/m1",
      ["https://evil.example"],
      undefined,
      "/app/../login",
    ]) {
      expect(safeDestination(value)).toBe("/app");
    }
    expect(safeDestination("/app")).toBe("/app");
  });
});
