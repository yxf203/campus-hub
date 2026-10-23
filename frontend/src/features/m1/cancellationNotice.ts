export function cancellationNotice(
  updatedEndsAt: string,
  previousEndsAt: string | undefined,
) {
  const shortened =
    previousEndsAt !== undefined &&
    Date.parse(updatedEndsAt) < Date.parse(previousEndsAt);
  return shortened ? "已取消预约，后续时段已释放。" : "预约已取消。";
}
