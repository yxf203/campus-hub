import { afterEach, beforeEach, describe, expect, it } from "vitest";
import type { AxiosAdapter, AxiosResponse } from "axios";
import { api, clearCsrf } from "../src/shared/api/client";

const apiModules = import.meta.glob("../src/features/m1/api/*.ts", {
  eager: true,
});
type BookingApi = {
  listAvailableRooms: (query: Record<string, unknown>) => Promise<unknown>;
  listAvailableSeats: (query: Record<string, unknown>) => Promise<unknown>;
  createBooking: (input: Record<string, unknown>) => Promise<unknown>;
  getMyBookings: (history?: boolean) => Promise<unknown>;
  cancelBooking: (id: string) => Promise<unknown>;
  checkInBooking: (id: string, dailyCode: string) => Promise<unknown>;
  getDailyCheckInCode: (roomCode: string) => Promise<unknown>;
};

function getBookingApi() {
  const module = Object.entries(apiModules).find(([path]) =>
    path.endsWith("/booking.ts"),
  )?.[1];
  expect(
    module,
    "M1 booking API should expose the availability and booking operations",
  ).toBeDefined();
  return module as BookingApi;
}

describe("M1 booking API", () => {
  const originalAdapter = api.defaults.adapter;
  const calls: {
    url: string;
    method: string;
    params: unknown;
    data: unknown;
    headers: unknown;
  }[] = [];

  beforeEach(() => {
    calls.length = 0;
    clearCsrf();
    api.defaults.adapter = (async (config) => {
      calls.push({
        url: config.url ?? "",
        method: config.method ?? "get",
        params: config.params,
        data: config.data,
        headers: config.headers,
      });
      const data =
        config.url === "/m1/csrf"
          ? { token: "m1-test-token", headerName: "X-M1-CSRF" }
          : config.method === "post"
            ? { id: "7e6a0c81-16b8-4d5e-b3c8-5c64f89d120a" }
            : [];
      return {
        data,
        status: 200,
        statusText: "OK",
        headers: {},
        config,
      } as AxiosResponse;
    }) as AxiosAdapter;
  });

  afterEach(() => {
    api.defaults.adapter = originalAdapter;
    clearCsrf();
  });

  it("uses the contract query parameters for room and seat availability", async () => {
    const bookingApi = getBookingApi();
    const query = {
      date: "2030-01-02",
      startsAt: "2030-01-02T09:00:00+08:00",
      durationHours: 2,
    };

    await bookingApi.listAvailableRooms(query);
    await bookingApi.listAvailableSeats({
      ...query,
      roomCode: "LIB-A",
      outletType: "FIXED",
    });

    expect(calls.map(({ url }) => url)).toEqual(["/m1/rooms", "/m1/seats"]);
    expect(calls[0].params).toEqual(query);
    expect(calls[1].params).toEqual({
      ...query,
      roomCode: "LIB-A",
      outletType: "FIXED",
    });
  });

  it("creates a booking with only the selected seat and time interval", async () => {
    const bookingApi = getBookingApi();
    const input = {
      seatCode: "SEAT-A1",
      startsAt: "2030-01-02T09:00:00+08:00",
      endsAt: "2030-01-02T11:00:00+08:00",
    };

    await bookingApi.createBooking(input);

    expect(calls.map(({ url }) => url)).toEqual(["/m1/csrf", "/m1/bookings"]);
    expect(JSON.parse(calls[1].data as string)).toEqual(input);
    expect(
      (calls[1].headers as { get(name: string): string | undefined }).get(
        "X-M1-CSRF",
      ),
    ).toBe("m1-test-token");
  });

  it("loads only the current user's bookings using the history filter", async () => {
    const bookingApi = getBookingApi();

    await bookingApi.getMyBookings();
    await bookingApi.getMyBookings(true);

    expect(calls.map(({ url }) => url)).toEqual([
      "/m1/bookings/mine",
      "/m1/bookings/mine",
    ]);
    expect(calls.map(({ params }) => params)).toEqual([
      { history: false },
      { history: true },
    ]);
  });

  it("cancels and checks in through CSRF-protected booking operations", async () => {
    const bookingApi = getBookingApi();
    const id = "7e6a0c81-16b8-4d5e-b3c8-5c64f89d120a";

    await bookingApi.cancelBooking(id);
    await bookingApi.checkInBooking(id, "123456");

    expect(calls.map(({ url, method }) => `${method} ${url}`)).toEqual([
      "get /m1/csrf",
      `post /m1/bookings/${id}/cancel`,
      `post /m1/bookings/${id}/check-in`,
    ]);
    expect(JSON.parse(calls[2].data as string)).toEqual({
      dailyCode: "123456",
    });
    expect(
      (calls[2].headers as { get(name: string): string | undefined }).get(
        "X-M1-CSRF",
      ),
    ).toBe("m1-test-token");
  });

  it("requests the server-generated room daily code", async () => {
    const bookingApi = getBookingApi();

    await bookingApi.getDailyCheckInCode("ROOM A/1");

    expect(calls[0].url).toBe("/m1/rooms/ROOM%20A%2F1/daily-code");
  });
});
