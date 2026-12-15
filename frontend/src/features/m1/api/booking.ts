import { api } from "../../../shared/api/client";
import type {
  Booking,
  CreateBookingInput,
  DailyCheckInCode,
  RoomAvailability,
  SeatAvailability,
  SeatAvailabilityQuery,
} from "../types";

export async function listAvailableRooms(query: SeatAvailabilityQuery) {
  return (await api.get<RoomAvailability[]>("/m1/rooms", { params: query }))
    .data;
}

export async function listAvailableSeats(query: SeatAvailabilityQuery) {
  return (await api.get<SeatAvailability[]>("/m1/seats", { params: query }))
    .data;
}

export async function createBooking(input: CreateBookingInput) {
  return (await api.post<Booking>("/m1/bookings", input)).data;
}

export async function getMyBookings(history = false) {
  return (
    await api.get<Booking[]>("/m1/bookings/mine", { params: { history } })
  ).data;
}

export async function getBooking(id: string) {
  return (await api.get<Booking>(`/m1/bookings/${encodeURIComponent(id)}`))
    .data;
}

export async function cancelBooking(id: string) {
  return (
    await api.post<Booking>(`/m1/bookings/${encodeURIComponent(id)}/cancel`)
  ).data;
}

export async function checkInBooking(id: string, dailyCode: string) {
  return (
    await api.post<Booking>(`/m1/bookings/${encodeURIComponent(id)}/check-in`, {
      dailyCode,
    })
  ).data;
}

export async function getDailyCheckInCode(roomCode: string) {
  return (
    await api.get<DailyCheckInCode>(
      `/m1/rooms/${encodeURIComponent(roomCode)}/daily-code`,
    )
  ).data;
}
