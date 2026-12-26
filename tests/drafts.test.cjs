const vm=require('node:vm'),fs=require('node:fs'),assert=require('node:assert/strict');
const nodes=new Map(),values=new Map();
function node(){return {hidden:false,textContent:'',value:'',checked:false,addEventListener(){},replaceChildren(){},closest(){return node();},classList:{toggle(){}}};}
const $=key=>{if(!nodes.has(key))nodes.set(key,node());return nodes.get(key);};
const fields={};for(const key of ['category','phase','unitName','title','startDate','endDate','startTime','endTime','rangeId','location','memo','reason','useTimes'])fields[key]=node();$('#event-form').elements=fields;
const storage={getItem:key=>values.get(key)||null,setItem:(key,value)=>values.set(key,value),removeItem:key=>values.delete(key)};
const context=vm.createContext({tr:s=>s,serverMessage:s=>s,uiLanguage:'ko',uiLocale:'ko-KR',$,state:{calendarId:'cal',me:{id:'member',admin:false},demo:false},localStorage:storage,sessionStorage:storage,Date,JSON,Array,Object,clearTimeout(){},setTimeout(){},window:{addEventListener(){}},crypto:require('node:crypto').webcrypto,run:f=>f,updateRangeVisibility(){},toast(){},console});
vm.runInContext(fs.readFileSync('public/planning.js','utf8'),context);
(async()=>{
  vm.runInContext("prepareDraft(null,true);draftDirty=true;",context);fields.title.value='오프라인 초안';fields.category.value='SHOOTING';fields.startDate.value='2026-11-03';fields.endDate.value='2026-11-05';fields.rangeId.value='range-a';vm.runInContext('saveEventDraft()',context);
  assert.equal(JSON.parse(values.get('yunseul-event-drafts:v1:cal:member')).new.fields.title,'오프라인 초안');
  fields.title.value='';await $('#restore-event-draft').onclick();assert.equal(fields.title.value,'오프라인 초안');
  vm.runInContext("state.me.id='other';",context);assert.equal(vm.runInContext('Object.keys(readDrafts()).length',context),0);
  vm.runInContext("state.me.id='member';state.calendarId='different';",context);assert.equal(vm.runInContext('Object.keys(readDrafts()).length',context),0);
  vm.runInContext("state.calendarId='cal';prepareDraft({id:'event',version:'v1'},true);draftDirty=true;saveEventDraft();prepareDraft({id:'event',version:'v2'},true);",context);
  assert.throws(()=>$('#restore-event-draft').onclick(),/원본 일정이 변경/);
  vm.runInContext('clearEventDraft()',context);assert.equal(vm.runInContext('!!readDrafts().event',context),false);assert.equal(vm.runInContext('!!readDrafts().new',context),true);
  vm.runInContext("prepareDraft(null,true);",context);
  const token1=vm.runInContext("rememberEventSubmission({title:'응답 유실 재시도',category:'SHOOTING'})",context);
  const token2=vm.runInContext("rememberEventSubmission({title:'응답 유실 재시도',category:'SHOOTING'})",context);assert.equal(token1,token2);
  const token3=vm.runInContext("rememberEventSubmission({title:'다른 입력',category:'SHOOTING'})",context);assert.notEqual(token1,token3);
  vm.runInContext("prepareDraft(null,true);",context);assert.equal(vm.runInContext("rememberEventSubmission({title:'다른 입력',category:'SHOOTING'})",context),token3);
  const originalSet=storage.setItem;storage.setItem=()=>{throw new Error('storage unavailable');};
  const privateToken=vm.runInContext("rememberEventSubmission({title:'저장소 차단 브라우저',category:'SHOOTING'})",context);
  assert.equal(vm.runInContext("rememberEventSubmission({title:'저장소 차단 브라우저',category:'SHOOTING'})",context),privateToken);storage.setItem=originalSet;
  console.log('PASS: offline draft field restoration, calendar/account isolation, stale version rejection and successful-save cleanup');
})().catch(error=>{console.error(error);process.exitCode=1;});
