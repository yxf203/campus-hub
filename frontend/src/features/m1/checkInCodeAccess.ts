import axios from "axios";
import { errorMessage } from "../../shared/api/client";
import { getDailyCheckInCode } from "./api/booking";
import type { DailyCheckInCode } from "./types";

export async function loadDailyCheckInCode(_roomCode: string): Promise<{
  dailyCode: DailyCheckInCode | null;
  permissionDenied: boolean;
  error: string;
}> {
  try {
    return {
      dailyCode: await getDailyCheckInCode(_roomCode),
      permissionDenied: false,
      error: "",
    };
  } catch (cause) {
    if (axios.isAxiosError(cause) && cause.response?.status === 403) {
      return { dailyCode: null, permissionDenied: true, error: "" };
    }
    return {
      dailyCode: null,
      permissionDenied: false,
      error: errorMessage(cause, "签到信息暂时无法加载。"),
    };
  }
}

export function shouldShowDailyCodePermissionNotice(
  permissionDenied: boolean,
  checkedIn: boolean,
): boolean {
  return permissionDenied && !checkedIn;
}
