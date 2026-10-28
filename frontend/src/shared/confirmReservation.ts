import { h } from "vue";
import { ElMessageBox } from "element-plus";

export function reservationTime(value: string) {
  return new Intl.DateTimeFormat("zh-CN", {
    timeZone: "Asia/Shanghai",
    dateStyle: "medium",
    timeStyle: "short",
    hour12: false,
  }).format(new Date(value));
}

export async function confirmReservation(
  title: string,
  details: string[],
): Promise<boolean> {
  try {
    await ElMessageBox.confirm(
      h(
        "div",
        {
          style: {
            whiteSpace: "pre-wrap",
            overflowWrap: "anywhere",
            lineHeight: "1.8",
          },
        },
        details.join("\n"),
      ),
      title,
      {
        confirmButtonText: "确认提交",
        cancelButtonText: "返回修改",
        closeOnClickModal: false,
      },
    );
    return true;
  } catch (reason) {
    if (reason === "cancel" || reason === "close") return false;
    throw reason;
  }
}
