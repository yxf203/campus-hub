// Local administration and isolated test fixtures. Never run with application credentials.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { randomUUID } from 'node:crypto';
import { spawnSync } from 'node:child_process';
const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const [command, ...args] = process.argv.slice(2);
const options = {};
for (let i=0;i<args.length;i+=2) {
  if (!args[i].startsWith('--') || !args[i+1] || args[i+1].startsWith('--')) throw new Error('Arguments must be --name value');
  options[args[i].slice(2)] = args[i+1];
}
const env = {...process.env};
if (options['env-file']) {
  for (const line of fs.readFileSync(path.resolve(root,options['env-file']),'utf8').split(/\r?\n/)) {
    const match=line.match(/^([A-Z][A-Z0-9_]*)=(.*)$/);
    if(match && !Object.hasOwn(env,match[1])) env[match[1]]=match[2].replace(/^(['"])(.*)\1$/,'$2');
  }
}
const url = new URL((env.DB_URL ?? '').replace(/^jdbc:/,''));
if(url.protocol!=='postgresql:' || !['127.0.0.1','localhost','[::1]'].includes(url.hostname) || url.username || url.password)
  throw new Error('Only explicit loopback PostgreSQL URLs without embedded credentials are accepted');
if(options.database) url.pathname='/'+options.database;
const database=url.pathname.slice(1);
if(!['campus','campus_test','campus_e2e'].includes(database) || options['confirm-database']!==database)
  throw new Error('Confirm the exact target using --confirm-database '+database);
if(!env.DB_MIGRATION_USER || !env.DB_MIGRATION_PASSWORD) throw new Error('Migration credentials required; never print or commit them');
const pgLocal=path.join(root,'.tools/postgresql-18.3/bin/psql');
const psql=env.PSQL ?? (fs.existsSync(pgLocal)?pgLocal:'psql');
function sql(body,variables={}) {
  const argv=['-X','-h',url.hostname,'-p',url.port||'5432','-U',env.DB_MIGRATION_USER,'-d',database,'-v','ON_ERROR_STOP=1'];
  for(const [key,value]of Object.entries(variables)) argv.push('-v',key+'='+value);
  const result=spawnSync(psql,argv,{cwd:root,env:{...env,PGPASSWORD:env.DB_MIGRATION_PASSWORD},input:body,encoding:'utf8'});
  if(result.error || result.status!==0) throw new Error('Database operation failed: '+(result.error?.message ?? result.stderr));
}
function required(name) { if(!options[name]?.trim()) throw new Error('--'+name+' is required'); return options[name].trim(); }
function grant(username,by) {
  if(!/^[a-z0-9._-]{1,64}$/.test(username)) throw new Error('Use the normalized username');
  sql(String.raw`BEGIN;
SELECT id FROM iam_user WHERE username=:'username' AND enabled=true \gset target_
INSERT INTO m2_user_permission(user_id,permission_code,assigned_by)
SELECT :target_id,code,:'by' FROM (VALUES ('m2:classroom:read'),('m2:application:create'),('m2:application:self:read')) permissions(code)
ON CONFLICT(user_id,permission_code) DO NOTHING;
COMMIT;`,{username,by});
}
function fixtures() {
  if(!['campus_test','campus_e2e'].includes(database)) throw new Error('Synthetic fixtures require campus_test or campus_e2e, never campus');
  const code='E2E-M2-'+randomUUID().slice(0,8);
  const closed='E2E-CLOSED-'+randomUUID().slice(0,8);
  sql(String.raw`BEGIN;
INSERT INTO m1_room(room_code,name,building_code) VALUES (:'room','M2 合成浏览器测试教室','JA'),(:'closed','M2 未配置测试教室','JA');
INSERT INTO m1_opening_hour(room_code,day_of_week,opens_at,closes_at)
SELECT code,n,'07:00','22:00' FROM (VALUES (:'room'),(:'closed')) rooms(code) CROSS JOIN generate_series(1,7) n;
INSERT INTO m2_room_policy(room_code,enabled,max_attendees,verification_source,verified_by,verified_at)
VALUES (:'room',true,30,'Synthetic automated fixture; not a real classroom capacity','automated-e2e',now());
COMMIT;`,{room:code,closed});
  grant('member','isolated-e2e-fixture');
  return {room:code,closed};
}
try {
  if(command==='grant') { grant(required('username'),required('assigned-by')); console.log('Granted only M2 query/create/self-read on '+database+'. No M1 role changed.'); }
  else if(command==='policy') {
    const max=Number(required('max-attendees'));
    if(!Number.isSafeInteger(max)||max<1||max>2147483647) throw new Error('max-attendees must be a positive integer');
    sql(String.raw`BEGIN;
SELECT room_code FROM v_m1_m2_room WHERE room_code=:'room' \gset target_
INSERT INTO m2_room_policy(room_code,enabled,max_attendees,verification_source,verified_by,verified_at)
VALUES (:'target_room_code',true,:max,:'source',:'by',now());
COMMIT;`,{room:required('room-code'),max,source:required('source'),by:required('verified-by')});
    console.log('New M2 policy recorded with provenance. Existing policies are never silently overwritten.');
  } else if(command==='browser') {
    const fixture=fixtures(); const nodeDir=path.dirname(process.execPath);
    const testEnv={...env,PATH:nodeDir+path.delimiter+env.PATH,M2_E2E_ROOM:fixture.room,M2_E2E_CLOSED_ROOM:fixture.closed};
    if(options['base-url']) testEnv.E2E_BASE_URL=options['base-url'];
    const cache=path.join(root,'.local/playwright');if(fs.existsSync(cache)&&!testEnv.PLAYWRIGHT_BROWSERS_PATH)testEnv.PLAYWRIGHT_BROWSERS_PATH=cache;
    const result=spawnSync(process.execPath,[path.join(root,'frontend/node_modules/@playwright/test/cli.js'),'test'],{cwd:path.join(root,'frontend'),env:testEnv,stdio:'inherit'});
    if(result.error||result.status!==0) process.exitCode=1;
  } else throw new Error('Use grant | policy | browser with --confirm-database and explicit inputs. See docs/m2-implementation-guide.md');
} catch(e) { console.error(e.message); process.exitCode=1; }
