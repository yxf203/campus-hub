import { createSSRApp, h } from "vue";
import { renderToString } from "@vue/server-renderer";
import { createMemoryHistory, createRouter } from "vue-router";
import { describe, expect, it } from "vitest";
import BookingCard from "../src/features/m1/components/BookingCard.vue";
import SeatResults from "../src/features/m1/components/SeatResults.vue";
import { hasAllPermissions } from "../src/app/authorization";
import { m1Routes } from "../src/features/m1/routes";

async function render(component: object, props: Record<string, unknown>) {
  const app = createSSRApp({ render: () => h(component, props) });
  app.use(
    createRouter({
      history: createMemoryHistory(),
      routes: [],
    }),
  );
  return renderToString(app);
}

const reservedBooking = {
  id: "booking-1",
  roomCode: "LIB-A",
  seatCode: "A-01",
  startsAt: "2030-10-23T01:00:00Z",
  endsAt: "2030-10-23T02:00:00Z",
  status: "RESERVED",
  createdAt: "2030-10-22T12:00:00Z",
  checkedInAt: null,
  cancellationSource: null,
};

describe("M1 permission-sensitive actions", () => {
  it("requires read and check-in permissions on the check-in route", () => {
    const route = m1Routes.find(
      (candidate) => candidate.name === "m1-booking-check-in",
    );

    expect(route?.meta?.m1Permissions).toEqual([
      "m1:booking:self:read",
      "m1:booking:self:check-in",
    ]);
  });

  it("requires both read and check-in permission before opening the check-in route", () => {
    expect(
      hasAllPermissions(
        ["m1:booking:self:check-in"],
        ["m1:booking:self:read", "m1:booking:self:check-in"],
      ),
    ).toBe(false);
    expect(
      hasAllPermissions(
        ["m1:booking:self:read", "m1:booking:self:check-in"],
        ["m1:booking:self:read", "m1:booking:self:check-in"],
      ),
    ).toBe(true);
  });

  it("does not offer booking from search results without booking:create", async () => {
    const html = await render(SeatResults, {
      seats: [
        {
          seatCode: "A-01",
          roomCode: "LIB-A",
          roomName: "图书馆",
          outletType: "NONE",
        },
      ],
      searched: true,
      loading: false,
      bookingSeatCode: null,
      preferredSeatCode: "",
      canBook: false,
    });

    expect(html).not.toContain('aria-label="预约座位 A-01"');
  });

  it("does not show cancel or check-in actions without their permissions", async () => {
    const html = await render(BookingCard, {
      booking: reservedBooking,
      actions: true,
      canCancel: false,
      canCheckIn: false,
      canRebook: false,
    });

    expect(html).not.toContain("取消预约");
    expect(html).not.toContain("去签到");
    expect(html).not.toContain("再约一次");
    expect(html).not.toContain('class="m1-booking-actions"');
  });

  it("shows only the booking actions granted by the permission set", async () => {
    const html = await render(BookingCard, {
      booking: reservedBooking,
      actions: true,
      canCancel: true,
      canCheckIn: false,
      canRebook: false,
    });

    expect(html).toContain("取消预约");
    expect(html).not.toContain("去签到");
    expect(html).not.toContain("再约一次");
  });
});
