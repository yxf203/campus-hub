"use strict";
const byId = id => document.getElementById(id);
const date = iso => new Date(iso).toLocaleString("zh-CN", {timeZone:"Asia/Shanghai", hour12:false});
const checks = [
  ["identity", "统一登录与 M2", "健康检查通过"],
  ["m1", "M1 座位预约", "未登录请求返回 401"],
  ["m3", "M3 物业报修", "健康检查通过"],
  ["version", "前端与登录服务", "版本一致"],
  ["database", "PostgreSQL", "迁移记录可读且成功"]
];
let expanded = false;
let records = [];
function cell(tag, value, cls) {
  const el = document.createElement(tag);
  el.textContent = value;
  if(cls) el.className = cls;
  return el;
}
function renderRows() {
  const table = byId("history");
  table.replaceChildren();
  for(const row of records.slice(0, expanded ? records.length : 5)){
    const tr = document.createElement("tr");
    tr.append(cell("td","V"+row.version),cell("td",row.description),cell("td",row.applied),
      cell("td",row.success ? "成功" : "失败", "status " + (row.success ? "good" : "bad")));
    table.append(tr);
  }
  byId("more").hidden = records.length <= 5;
  byId("more").textContent = expanded ? "收起" : "展开全部 "+records.length+" 条迁移";
}
function render(d, fresh){
  byId("stamp").textContent = "采集于 "+date(d.generated)+" 北京时间";
  const r = d.release;
  byId("source").textContent = r.id ? "发布记录 #"+r.id : "无记录";
  byId("build").textContent = r.build?.slice(0,12) || "不可用";
  byId("note").textContent = r.build==="febacb6708173c56d0b36a27a766c7e982d7b290"
    ? "手动触发部署 · 本机构建摘要" : "构建标识 · 可与发布记录对照";
  byId("full").textContent = r.build || "—";
  byId("digest").textContent = r.digest ? "SHA256 "+r.digest : "—";
  byId("released").textContent = r.time ? date(r.time) : "—";
  byId("version").textContent = d.version || "—";
  const count = checks.filter(([key])=>d.checks[key]).length;
  byId("total").textContent = fresh ? count+" / "+checks.length+" 项通过" : "记录已过期";
  byId("total").className = "tag "+(fresh && count===checks.length?"good":"bad");
  const list=byId("checks");
  list.replaceChildren();
  for(const [key,title,message] of checks){
    const ok = d.checks[key] && fresh;
    const line = document.createElement("li");
    line.append(cell("span",title),cell("span",ok ? message : fresh ? "请检查" : "待重新采集","status "+(ok?"good":"bad")));
    list.append(line);
  }
  records=d.migrations||[];
  byId("latest").textContent = records.length ? "V"+records[0].version : "—";
  byId("rows").textContent = records.length ? records.filter(r=>r.success).length+" / "+records.length+" 成功" : "暂无记录";
  renderRows();
}
let last;
async function refresh(){
  if(byId("reload").disabled) return;
  byId("reload").disabled=true;
  let msg="";
  try{
    const res=await fetch("/status.json",{cache:"no-store",credentials:"omit",signal:AbortSignal.timeout(7000)});
    if(!res.ok) throw Error();
    const d=await res.json();
    const fresh=Math.abs(Date.parse(res.headers.get("Date"))-Date.parse(d.generated))<65000;
    render(d,fresh);
    last=d;
    if(!fresh) msg="采集已超时，下方展示上一次记录。";
  }catch{
    msg="暂时无法连接云端，当前状态尚未确认。";
    if(last) render(last,false);
    else byId("stamp").textContent="等待重试";
  }finally{
    byId("warning").hidden=!msg;
    byId("warning").textContent=msg;
    byId("reload").disabled=false;
  }
}
byId("ip").textContent=location.hostname;
byId("more").onclick=()=>{expanded=!expanded;renderRows()};
byId("reload").onclick=refresh;
refresh();
setInterval(refresh,20000);
