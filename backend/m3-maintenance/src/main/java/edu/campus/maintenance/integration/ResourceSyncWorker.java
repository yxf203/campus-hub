package edu.campus.maintenance.integration;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import edu.campus.maintenance.workorder.WorkOrderService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ResourceSyncWorker {
    private record Task(UUID id, UUID claim, M1ResourceClient.Command command) {}
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final WorkOrderService orders;
    private final M1ResourceClient m1;
    private final int maxAttempts;
    private final Duration repairWithin;
    public ResourceSyncWorker(JdbcTemplate db, TransactionTemplate tx, WorkOrderService orders, M1ResourceClient m1,
        @Value("${m3.sync.max-attempts:5}") int maxAttempts, @Value("${m3.repair-within:24h}") Duration repairWithin) {
        if (maxAttempts < 1 || maxAttempts > 20 || repairWithin.isNegative() || repairWithin.isZero())
            throw new IllegalArgumentException("Invalid M3 sync/SLA configuration");
        this.db = db; this.tx = tx; this.orders = orders; this.m1 = m1; this.maxAttempts = maxAttempts; this.repairWithin = repairWithin;
    }
    /** The HTTP call is intentionally between transactions, never inside one. */
    public int runBatch() {
        int processed = 0;
        for (int i = 0; i < 20; i++) {
            Task task = tx.execute(status -> claim()); if (task == null) break;
            try { m1.apply(task.command()); tx.executeWithoutResult(status -> complete(task)); }
            catch (M1ResourceClient.Failure e) { tx.executeWithoutResult(status -> fail(task, e)); }
            processed++;
        }
        return processed;
    }
    private Task claim() {
        OffsetDateTime now = orders.now();
        var rows = db.queryForList("""
            SELECT * FROM m3_resource_task WHERE
              (state IN ('PENDING','RETRY') AND available_at<=?) OR (state='PROCESSING' AND lease_until<=?)
            ORDER BY available_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
            """, now, now);
        if (rows.isEmpty()) return null;
        var row = rows.getFirst(); UUID id = (UUID) row.get("id");
        int attempts = ((Number) row.get("attempts")).intValue();
        if (attempts >= maxAttempts) {
            db.update("UPDATE m3_resource_task SET state='MANUAL',last_code='LEASE_EXHAUSTED',claim_token=NULL,lease_until=NULL WHERE id=?", id);
            return null;
        }
        UUID claim = UUID.randomUUID();
        db.update("UPDATE m3_resource_task SET state='PROCESSING',attempts=attempts+1,claim_token=?,lease_until=? WHERE id=?", claim, now.plusMinutes(1), id);
        // Fetch through JDBC's typed time mapping; queryForList may return java.sql.Timestamp.
        return db.queryForObject("SELECT * FROM m3_resource_task WHERE id=?", (r, n) -> new Task(id, claim,
            new M1ResourceClient.Command(r.getObject("work_order_id", UUID.class), r.getLong("source_version"),
                r.getString("room_code"), r.getString("desired_state"), r.getObject("starts_at", OffsetDateTime.class), r.getString("reason"))), id);
    }
    private boolean owns(Task task) {
        return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS (SELECT 1 FROM m3_resource_task WHERE id=? AND state='PROCESSING' AND claim_token=?)", Boolean.class, task.id(), task.claim()));
    }
    private void complete(Task task) {
        var order = orders.locked(task.command().orderId());
        // Lock order then task in the same order as manual retry. A lease token fences late workers.
        db.queryForList("SELECT id FROM m3_resource_task WHERE id=? FOR UPDATE", task.id());
        if (!owns(task)) return;
        OffsetDateTime now = orders.now();
        String expected = "ACTIVE".equals(task.command().state()) ? "STARTING_REPAIR" : "RESTORING";
        if (order.resourceVersion() != task.command().sourceVersion() || !expected.equals(order.status())) {
            db.update("UPDATE m3_resource_task SET state='MANUAL',last_code='LOCAL_STATE_CONFLICT',claim_token=NULL,lease_until=NULL WHERE id=?", task.id());
            return;
        }
        if ("ACTIVE".equals(task.command().state())) {
            db.update("""
                UPDATE m3_work_order SET status='IN_REPAIR',repair_started_at=?,repair_deadline=?,version=version+1,updated_at=? WHERE id=?
                """, now, now.plus(repairWithin), now, order.id());
        } else {
            if (!order.acceptancePassed()) throw new IllegalStateException("Restoration requires persisted acceptance");
            db.update("UPDATE m3_work_order SET status='CLOSED',version=version+1,updated_at=? WHERE id=?", now, order.id());
        }
        db.update("UPDATE m3_resource_task SET state='COMPLETED',completed_at=?,last_code=NULL,claim_token=NULL,lease_until=NULL WHERE id=?", now, task.id());
        orders.event(order.id(), "ACTIVE".equals(task.command().state()) ? "REPAIR_STARTED" : "RESOURCE_RESTORED", "m3-service",
            "ACTIVE".equals(task.command().state()) ? "房间已下架，开始维修" : "已解除本工单的维修限制");
    }
    private void fail(Task task, M1ResourceClient.Failure failure) {
        db.queryForList("SELECT id FROM m3_resource_task WHERE id=? FOR UPDATE", task.id());
        if (!owns(task)) return;
        int attempts = db.queryForObject("SELECT attempts FROM m3_resource_task WHERE id=?", Integer.class, task.id());
        String next = failure.retryable() && attempts < maxAttempts ? "RETRY" : "MANUAL";
        db.update("UPDATE m3_resource_task SET state=?,available_at=?,last_code=?,claim_token=NULL,lease_until=NULL WHERE id=?",
            next, orders.now().plusSeconds(Math.min(300, 1L << Math.min(attempts, 8))), failure.code(), task.id());
    }
    @Component
    @ConditionalOnProperty(name="m3.sync.enabled", havingValue="true", matchIfMissing=true)
    public static class Trigger {
        private final ResourceSyncWorker worker;
        public Trigger(ResourceSyncWorker worker) { this.worker = worker; }
        @Scheduled(fixedDelayString="${m3.sync.delay-ms:5000}")
        public void run() { worker.runBatch(); }
    }
}
