package edu.campus.maintenance.notifications;

import java.util.UUID;
import edu.campus.maintenance.ApiException;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;

@Service
public class NotificationDeliveryService {
    public record NotificationIntent(@NotBlank @Size(max=160) String eventKey,
        @NotBlank String type, @Min(1) long recipientId, @NotBlank String subject, @NotBlank String text) {}

    /** TODO(member6): 验证受限服务来源；持久化意图并按来源+eventKey 去重，返回任务ID。
     * 接受任务不等于投递成功。邮箱来自可信验证来源，不信任客户端随意指定收件人。
     * 工单事件与通知意图须同事务保存；给 M1/M2 的接收 API 和令牌边界需另行接入。
     */
    public UUID enqueue(NotificationIntent intent) {
        throw ApiException.pending("通知接收");
    }

    /** TODO(member6): 持久化领取/租约、SMTP 尝试记录、退避、最大次数及人工处理入口。
     * 容忍 SMTP 极端崩溃窗口的少量重复，不宣称严格只发送一次；返回实际尝试数。
     */
    public int deliverPending(int batchSize) {
        throw ApiException.pending("通知投递");
    }
}
