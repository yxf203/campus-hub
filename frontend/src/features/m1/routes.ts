import type { RouteRecordRaw } from "vue-router";
import CreateRoomPage from "./pages/CreateRoomPage.vue";
import AdminRoomsPage from "./pages/AdminRoomsPage.vue";
import AdminRolesPage from "./pages/AdminRolesPage.vue";
import SearchSeatsPage from "./pages/SearchSeatsPage.vue";
import MyBookingsPage from "./pages/MyBookingsPage.vue";
import BookingHistoryPage from "./pages/BookingHistoryPage.vue";
import CheckInPage from "./pages/CheckInPage.vue";
import BookingDetailPage from "./pages/BookingDetailPage.vue";
import StatisticsPage from "./pages/StatisticsPage.vue";

export const m1Routes: RouteRecordRaw[] = [
  {
    path: "m1/search",
    name: "m1-search-seats",
    component: SearchSeatsPage,
    meta: { m1Permission: "m1:availability:read", title: "搜索并预约座位" },
  },
  {
    path: "m1/bookings",
    name: "m1-my-bookings",
    component: MyBookingsPage,
    meta: { m1Permission: "m1:booking:self:read", title: "我的预约" },
  },
  {
    path: "m1/bookings/history",
    name: "m1-booking-history",
    component: BookingHistoryPage,
    meta: { m1Permission: "m1:booking:self:read", title: "预约历史" },
  },
  {
    path: "m1/bookings/:bookingId/check-in",
    name: "m1-booking-check-in",
    component: CheckInPage,
    meta: {
      m1Permissions: ["m1:booking:self:read", "m1:booking:self:check-in"],
      title: "预约签到",
    },
  },
  {
    path: "m1/bookings/:bookingId",
    name: "m1-booking-detail",
    component: BookingDetailPage,
    meta: { m1Permission: "m1:booking:self:read", title: "预约详情" },
  },
  {
    path: "m1/admin/rooms/new",
    name: "m1-create-room",
    component: CreateRoomPage,
    meta: { m1Permission: "m1:rooms:create", title: "新建房间" },
  },
  {
    path: "m1/admin/rooms",
    name: "m1-admin-rooms",
    component: AdminRoomsPage,
    meta: { m1Permission: "m1:rooms:manage", title: "房间与座位管理" },
  },
  {
    path: "m1/admin/roles",
    name: "m1-admin-roles",
    component: AdminRolesPage,
    meta: { m1Permission: "m1:roles:manage", title: "M1 角色管理" },
  },
  {
    path: "m1/admin/statistics",
    name: "m1-admin-statistics",
    component: StatisticsPage,
    meta: { m1Permission: "m1:statistics:read", title: "预约统计" },
  },
];
