<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from "vue";
import { errorMessage } from "../../../shared/api/client";
import * as api from "../api";
import { actions, reportAttempt, statusText } from "../policy";
import type { ReportAttempt } from "../policy";
import type { Access, Detail, ReportInput, WorkOrder } from "../types";

const access = ref<Access | null>(null);
const rooms = ref<{ roomCode: string; name: string }[]>([]);
const orders = ref<WorkOrder[]>([]);
const detail = ref<Detail | null>(null);
const technicians = ref<string[]>([]);
const technician = ref("");
const note = ref("");
const acceptance = reactive<{ rating: number; evaluation: string }>({
  rating: 5,
  evaluation: "",
});
const error = ref("");
const notice = ref("");
const loading = ref(true);
const busy = ref(false);
const offset = ref(0);
let pendingReport: ReportAttempt | null = null;
let selection = 0;
let poll: ReturnType<typeof setInterval> | undefined;
let polling = false;
const form = reactive<ReportInput>({
  roomCode: "",
  title: "",
  description: "",
  priority: "NORMAL",
});
const allowed = computed(() =>
  access.value && detail.value
    ? actions(access.value, detail.value.order)
    : null,
);
const currentTask = computed(() => detail.value?.resourceTasks.at(-1));
const acceptanceSummary = computed(() => {
  const order = detail.value?.order;
  if (!order?.acceptancePassed) return "";
  return ["通过", order.rating ? `${order.rating} 分` : "", order.evaluation]
    .filter(Boolean)
    .join(" · ");
});
const needsSync = computed(
  () =>
    detail.value &&
    ["STARTING_REPAIR", "RESTORING"].includes(detail.value.order.status),
);
const time = (value: string | null) =>
  value
    ? new Date(value).toLocaleString("zh-CN", {
        timeZone: "Asia/Shanghai",
        hour12: false,
      })
    : "—";

async function load() {
  loading.value = true;
  error.value = "";
  try {
    const [me, roomList, list] = await Promise.all([
      api.getAccess(),
      api.getRooms(),
      api.getOrders(offset.value),
    ]);
    access.value = me;
    rooms.value = roomList;
    orders.value = list;
  } catch (e) {
    error.value = errorMessage(e);
  } finally {
    loading.value = false;
  }
}
async function selectOrder(id: string) {
  const sequence = ++selection;
  error.value = "";
  try {
    const result = await api.getDetail(id);
    if (sequence !== selection) return;
    detail.value = result;
    technicians.value = [];
    technician.value = result.order.assignedUsername ?? "";
    note.value = "";
    acceptance.rating = result.order.rating ?? 5;
    acceptance.evaluation = "";
    if (access.value && actions(access.value, result.order).assign) {
      const names = await api.getTechnicians(result.order.roomCode);
      if (sequence === selection) technicians.value = names;
    }
  } catch (e) {
    if (sequence === selection) error.value = errorMessage(e);
  }
}
async function submitReport() {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  notice.value = "";
  const input = {
    ...form,
    title: form.title.trim(),
    description: form.description.trim(),
  };
  pendingReport = reportAttempt(pendingReport, input);
  try {
    const order = await api.report(input, pendingReport.key);
    pendingReport = null;
    form.title = "";
    form.description = "";
    offset.value = 0;
    orders.value = await api.getOrders();
    await selectOrder(order.id);
    notice.value = "报修已提交";
  } catch (e) {
    error.value = errorMessage(e);
  } finally {
    busy.value = false;
  }
}
async function operate(
  action: Parameters<typeof api.change>[1],
  extra: Record<string, unknown> = {},
) {
  if (!detail.value || busy.value) return;
  busy.value = true;
  error.value = "";
  notice.value = "";
  const id = detail.value.order.id;
  try {
    await api.change(detail.value.order, action, extra);
    orders.value = await api.getOrders(offset.value);
    await selectOrder(id);
    notice.value = "操作已保存";
  } catch (e) {
    error.value = errorMessage(e);
  } finally {
    busy.value = false;
  }
}
async function decide(passed: boolean) {
  if (!detail.value || busy.value) return;
  const evaluation = acceptance.evaluation.trim();
  if (passed && !acceptance.rating) {
    error.value = "验收通过时请选择 1–5 分评分";
    return;
  }
  if (!passed && !evaluation) {
    error.value = "验收不通过时请填写原因，便于维修人员继续处理";
    return;
  }
  busy.value = true;
  error.value = "";
  notice.value = "";
  const id = detail.value.order.id;
  try {
    await api.accept(detail.value.order, {
      passed,
      rating: passed ? acceptance.rating : null,
      evaluation: evaluation || null,
    });
    orders.value = await api.getOrders(offset.value);
    await selectOrder(id);
    notice.value = passed ? "验收已通过，等待解除维修限制" : "已退回维修";
  } catch (e) {
    error.value = errorMessage(e);
  } finally {
    busy.value = false;
  }
}
async function page(delta: number) {
  offset.value = Math.max(0, offset.value + delta * 50);
  await load();
}
onMounted(async () => {
  await load();
  poll = setInterval(async () => {
    if (!needsSync.value || !detail.value || busy.value || polling) return;
    polling = true;
    const id = detail.value.order.id,
      sequence = selection;
    try {
      const result = await api.getDetail(id);
      if (sequence === selection) detail.value = result;
      orders.value = await api.getOrders(offset.value);
    } catch (e) {
      error.value = errorMessage(e);
    } finally {
      polling = false;
    }
  }, 5000);
});
onUnmounted(() => {
  if (poll) clearInterval(poll);
  selection++;
});
</script>

<template>
  <section class="maintenance" aria-labelledby="maintenance-title">
    <div class="heading">
      <div>
        <h1 id="maintenance-title">物业报修</h1>
        <p class="muted">提交校园设施故障，查看派单与维修进度。</p>
      </div>
      <RouterLink to="/app">返回工作区</RouterLink>
    </div>
    <p v-if="error" role="alert" class="form-error">{{ error }}</p>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="loading" role="status">正在加载工单…</p>
    <button v-if="!access && !loading" @click="load">重新加载</button>
    <template v-if="access">
      <div class="columns">
        <section class="panel" aria-labelledby="report-title">
          <h2 id="report-title">提交报修</h2>
          <form @submit.prevent="submitReport">
            <label for="m3-room">房间</label>
            <select
              id="m3-room"
              v-model="form.roomCode"
              required
              :disabled="busy"
            >
              <option disabled value="">请选择房间</option>
              <option
                v-for="room in rooms"
                :key="room.roomCode"
                :value="room.roomCode"
              >
                {{ room.name }}（{{ room.roomCode }}）
              </option>
            </select>
            <p v-if="!rooms.length" class="muted">
              暂无可报修的房间，请联系管理员。
            </p>
            <label for="m3-title">故障标题</label>
            <input
              id="m3-title"
              v-model="form.title"
              required
              maxlength="120"
              :disabled="busy"
              placeholder="例如：顶灯无法开启"
            />
            <label for="m3-description">故障描述</label>
            <textarea
              id="m3-description"
              v-model="form.description"
              required
              maxlength="3000"
              rows="4"
              :disabled="busy"
              placeholder="请说明位置、现象与影响，避免填写无关个人信息。"
            />
            <label for="m3-priority">紧急程度</label>
            <select id="m3-priority" v-model="form.priority" :disabled="busy">
              <option value="NORMAL">普通</option>
              <option value="URGENT">紧急</option>
            </select>
            <el-button
              type="primary"
              native-type="submit"
              :loading="busy"
              :disabled="!rooms.length"
              >提交报修</el-button
            >
          </form>
        </section>
        <section class="panel" aria-labelledby="orders-title">
          <div class="heading">
            <h2 id="orders-title">工单列表</h2>
            <el-button :disabled="busy || loading" @click="load"
              >刷新列表</el-button
            >
          </div>
          <p v-if="!orders.length" class="muted">当前没有可查看的工单。</p>
          <ul class="orders">
            <li v-for="order in orders" :key="order.id">
              <button
                class="order-link"
                :aria-pressed="detail?.order.id === order.id"
                :disabled="busy"
                @click="selectOrder(order.id)"
              >
                <strong>{{ order.title }}</strong
                ><span>{{ statusText[order.status] }}</span>
                <small
                  >{{ order.roomCode }} · {{ time(order.createdAt) }}</small
                >
              </button>
            </li>
          </ul>
          <div class="buttons">
            <el-button
              :disabled="offset === 0 || loading || busy"
              @click="page(-1)"
              >上一页</el-button
            ><el-button
              :disabled="orders.length < 50 || loading || busy"
              @click="page(1)"
              >下一页</el-button
            >
          </div>
        </section>
      </div>
      <section
        v-if="detail && allowed"
        class="panel details"
        aria-labelledby="detail-title"
      >
        <div class="heading">
          <h2 id="detail-title">{{ detail.order.title }}</h2>
          <el-button :disabled="busy" @click="selectOrder(detail.order.id)"
            >刷新详情</el-button
          >
        </div>
        <p class="description">{{ detail.order.description }}</p>
        <dl>
          <dt>状态</dt>
          <dd>{{ statusText[detail.order.status] }}</dd>
          <dt>房间 / 紧急程度</dt>
          <dd>
            {{ detail.order.roomCode }} /
            {{ detail.order.priority === "URGENT" ? "紧急" : "普通" }}
          </dd>
          <dt>维修人员</dt>
          <dd>{{ detail.order.assignedUsername ?? "待分配" }}</dd>
          <dt>开始维修截止</dt>
          <dd>{{ time(detail.order.startDeadline) }}</dd>
          <dt>提交验收截止</dt>
          <dd>{{ time(detail.order.repairDeadline) }}</dd>
          <template v-if="detail.order.acceptancePassed">
            <dt>验收结果</dt>
            <dd>{{ acceptanceSummary }}</dd>
          </template>
          <dt v-if="detail.order.escalationLevel > 0">升级层级</dt>
          <dd v-if="detail.order.escalationLevel > 0">
            {{ detail.order.escalationLevel }}
          </dd>
        </dl>
        <p v-if="needsSync" role="status">
          {{
            detail.order.status === "STARTING_REPAIR"
              ? "正在确认维修下架，确认后将进入维修中。"
              : "正在解除本工单造成的限制，确认后将完成工单。"
          }}
        </p>
        <p
          v-if="currentTask?.state === 'MANUAL'"
          role="alert"
          class="form-error"
        >
          资源同步未完成，需要处理。请联系调度员或维修人员检查后重试。
        </p>
        <p v-if="currentTask?.state === 'RETRY'" role="status">
          资源服务暂时不可用，系统将自动重试。
        </p>
        <p v-if="detail.order.status === 'WAITING_ACCEPTANCE'" role="status">
          {{
            allowed.accept
              ? "维修记录已提交，请确认处理结果并完成验收评价。"
              : "维修记录已提交，等待报修人验收。"
          }}
        </p>
        <form
          v-if="allowed.assign"
          @submit.prevent="
            operate('assign', { technicianUsername: technician })
          "
        >
          <label for="m3-technician">指派维修人员</label
          ><select
            id="m3-technician"
            v-model="technician"
            required
            :disabled="busy"
          >
            <option disabled value="">请选择</option>
            <option v-for="name in technicians" :key="name" :value="name">
              {{ name }}
            </option>
          </select>
          <p v-if="!technicians.length" class="muted">
            暂无具备该房间维修权限的人员，请联系管理员配置。
          </p>
          <el-button
            native-type="submit"
            :loading="busy"
            :disabled="!technicians.includes(technician)"
            >保存派单</el-button
          >
        </form>
        <form
          v-if="allowed.note"
          @submit.prevent="operate('repair-notes', { note })"
        >
          <label for="m3-note">维修记录</label
          ><textarea
            id="m3-note"
            v-model="note"
            required
            maxlength="3000"
            rows="3"
            :disabled="busy"
            placeholder="填写检查、处理过程和处理结果"
          />
          <el-button native-type="submit" :loading="busy"
            >保存维修记录</el-button
          >
        </form>
        <form v-if="allowed.accept" @submit.prevent="decide(true)">
          <h3>验收评价</h3>
          <label for="m3-rating">验收评分</label>
          <select
            id="m3-rating"
            v-model.number="acceptance.rating"
            :disabled="busy"
          >
            <option :value="5">5 分 · 非常满意</option>
            <option :value="4">4 分 · 满意</option>
            <option :value="3">3 分 · 一般</option>
            <option :value="2">2 分 · 不满意</option>
            <option :value="1">1 分 · 很不满意</option>
          </select>
          <label for="m3-evaluation">验收评价</label>
          <textarea
            id="m3-evaluation"
            v-model="acceptance.evaluation"
            maxlength="1000"
            rows="3"
            :disabled="busy"
            placeholder="通过时可选填；不通过时请说明需要继续处理的问题。"
          />
          <div class="buttons">
            <el-button
              type="primary"
              native-type="submit"
              :loading="busy"
              >验收通过</el-button
            >
            <el-button
              type="danger"
              native-type="button"
              :disabled="busy"
              @click="decide(false)"
              >验收不通过</el-button
            >
          </div>
        </form>
        <div class="buttons">
          <el-button
            v-if="allowed.start"
            type="primary"
            :loading="busy"
            @click="operate('start')"
            >开始维修</el-button
          >
          <el-button
            v-if="allowed.submit"
            type="primary"
            :loading="busy"
            @click="operate('submit')"
            >提交完工验收</el-button
          >
          <el-button
            v-if="allowed.cancel"
            :loading="busy"
            @click="operate('cancel')"
            >撤销报修</el-button
          >
          <el-button
            v-if="
              allowed.retry &&
              ['MANUAL', 'RETRY'].includes(currentTask?.state ?? '')
            "
            :loading="busy"
            @click="operate('sync/retry')"
            >重试资源同步</el-button
          >
        </div>
        <h3>处理记录</h3>
        <ol class="timeline">
          <li v-for="event in detail.events" :key="event.id">
            <p class="description">{{ event.detail }}</p>
            <small
              >{{ event.actorUsername }} · {{ time(event.createdAt) }}</small
            >
          </li>
        </ol>
      </section>
    </template>
  </section>
</template>

<style scoped>
.maintenance {
  display: grid;
  gap: var(--space-6);
}
.heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  flex-wrap: wrap;
}
h1,
h2,
h3,
p {
  margin: 0 0 var(--space-3);
}
h1 {
  font-size: 28px;
}
h2 {
  font-size: 20px;
}
.columns {
  display: grid;
  grid-template-columns: minmax(240px, 1fr) minmax(280px, 1.4fr);
  gap: var(--space-6);
  align-items: start;
}
.panel {
  background: var(--color-surface);
  border: 1px solid
    color-mix(in srgb, var(--color-muted) 25%, var(--color-surface));
  border-radius: var(--radius);
  padding: var(--space-6);
  min-width: 0;
}
form {
  display: grid;
  gap: var(--space-3);
  margin: var(--space-4) 0;
}
input,
select,
textarea {
  width: 100%;
  min-height: 40px;
  box-sizing: border-box;
  border: 1px solid
    color-mix(in srgb, var(--color-muted) 40%, var(--color-surface));
  border-radius: var(--radius);
  padding: var(--space-2) var(--space-3);
  font: inherit;
  color: inherit;
  background: var(--color-surface);
}
textarea {
  resize: vertical;
}
button:focus-visible,
input:focus-visible,
select:focus-visible,
textarea:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 3px;
}
.orders {
  list-style: none;
  padding: 0;
  margin: var(--space-3) 0;
}
.order-link {
  width: 100%;
  border: 0;
  border-bottom: 1px solid
    color-mix(in srgb, var(--color-muted) 20%, var(--color-surface));
  background: transparent;
  padding: var(--space-4) var(--space-2);
  text-align: left;
  display: grid;
  gap: var(--space-2);
  cursor: pointer;
  font: inherit;
  overflow-wrap: anywhere;
}
.order-link[aria-pressed="true"] {
  background: color-mix(in srgb, var(--color-primary) 8%, var(--color-surface));
}
small,
.muted {
  color: var(--color-muted);
}
dl {
  display: grid;
  grid-template-columns: minmax(100px, 160px) 1fr;
  gap: var(--space-3);
}
dt {
  color: var(--color-muted);
}
dd {
  margin: 0;
  overflow-wrap: anywhere;
}
.buttons {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-3);
  margin: var(--space-4) 0;
}
.buttons :deep(.el-button + .el-button) {
  margin-left: 0;
}
.description {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.timeline {
  padding-left: var(--space-6);
}
.timeline li {
  padding: var(--space-3) 0;
}
@media (max-width: 760px) {
  .columns {
    grid-template-columns: 1fr;
  }
  .panel {
    padding: var(--space-4);
  }
}
</style>
