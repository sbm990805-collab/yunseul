let planningSequence=0, draftTimer, draftContext=null, draftDirty=false, pendingEventSubmission=null;
function resetPlanning(){pendingEventSubmission=null;planningSequence++;clearTimeout(draftTimer);draftContext=null;$('#demo-banner').hidden=true;$('#poll-items').replaceChildren();$('#admin-leave-items').replaceChildren();$('#event-draft-tools').hidden=true;}
function renderPlanning(){
  $('#demo-banner').hidden=!state.demo;$('#open-admin-leave').hidden=!state.me.admin;
  $('#switch-demo-role').textContent=state.me.admin?tr('참여자로 바꾸기'):tr('관리자로 바꾸기');
  $('#sidebar-invite')?.classList.toggle('demo-content',!!state.demo);
  $('#invite-title').closest('section').hidden=!!state.demo;
  if(state.demo){$('#open-report').hidden=!state.me.admin;$('#auto-report-banner').hidden=true;$('#open-management').hidden=true;$('#admin').hidden=true;$('#approval-button').hidden=true;}
  else $('#approval-button').hidden=!state.me.admin;
}
function planningButton(text,fn,className=''){const button=element('button',text,className);button.type='button';button.onclick=run(fn);return button;}
async function startDemo(role){await api('demo/start',{role,language:uiLanguage});await refresh();toast(tr('실제 데이터와 분리된 체험 모드입니다.'));}
$('#start-demo-admin').onclick=run(()=>startDemo('admin'));$('#start-demo-member').onclick=run(()=>startDemo('member'));
$('#switch-demo-role').onclick=run(async()=>{await api('demo/role',{role:state.me.admin?'member':'admin'});if(typeof resetChat==='function')resetChat();await refresh();});
$('#exit-demo').onclick=run(async()=>{try{draftStore().removeItem(draftKey());}catch{}await api('logout',{});showAuth();toast(tr('체험을 종료했습니다. 실제 캘린더는 로그인해서 이용하세요.'));});
function addPollDate(value=''){
  const list=$('#poll-date-options');if(list.children.length>=10)return toast(tr('후보 날짜는 최대 10개입니다.'));
  const row=element('div',undefined,'poll-date-row'),label=element('label',tr('후보 날짜')),input=element('input');input.type='date';input.name='candidate';input.required=true;input.value=value;label.append(input);row.append(label,planningButton(tr('제외'),()=>{if(list.children.length<=2)throw new Error(tr('후보 날짜는 최소 2개가 필요합니다.'));row.remove();}));list.append(row);window.enhanceDateInput?.(input);
}
async function loadPolls(){const sequence=++planningSequence,owner=state?.me.id,calendar=state?.calendarId;const data=await api('planning');if(!state||calendar!==state.calendarId||owner!==state.me.id||sequence!==planningSequence)return;const list=$('#poll-items');list.replaceChildren();$('#poll-status').textContent=data.polls.length+tr('개 투표 · 가능한 날짜 복수 선택 · 선택 해제 후 저장하면 내 투표 취소');
  for(const poll of data.polls){const card=element('article',undefined,'planning-card'),form=element('form');card.append(element('h3',poll.title),element('p',poll.ownerName+tr(' · 마감 ')+poll.closesOn+' · '+poll.voters+tr('명 응답 · ')+(poll.closed?tr('마감'):tr('진행 중')),'muted'));
    for(const option of poll.options){const label=element('label',undefined,'poll-choice'),input=element('input');input.type='checkbox';input.name='date';input.value=option.date;input.checked=option.selected;input.disabled=poll.closed;label.append(input,element('span',option.date),element('strong',option.count+tr('명')));form.append(label);}
    if(!poll.closed){const submit=element('button',tr('내 선택 저장'),'primary');submit.type='submit';form.append(submit);form.onsubmit=run(async()=>{submit.disabled=true;try{await api('polls/vote',{id:poll.id,dates:Array.from(form.querySelectorAll('input:checked'),input=>input.value)});await loadPolls();toast(tr('투표를 저장했습니다.'));}finally{submit.disabled=false;}});if(poll.canClose)form.append(planningButton(tr('투표 마감'),async()=>{if(confirm(tr('투표를 마감하면 더 이상 응답을 변경할 수 없습니다. 마감할까요?'))){await api('polls/close',{id:poll.id});await loadPolls();}}));}card.append(form);list.append(card);}
  if(!data.polls.length)list.append(element('p',tr('아직 등록된 투표가 없습니다. 후보 날짜를 모아 첫 투표를 만들어 보세요.'),'muted'));
}
$('#open-date-polls').onclick=run(async()=>{if(!$('#poll-date-options').children.length){addPollDate();addPollDate();}$('#planning-dialog').showModal();await loadPolls();});$('#close-planning').onclick=()=>{$('#planning-dialog').close();planningSequence++;};$('#refresh-polls').onclick=run(loadPolls);$('#add-poll-date').onclick=()=>addPollDate();
$('#poll-create-form').onsubmit=run(async()=>{const form=$('#poll-create-form'),button=form.querySelector('[type=submit]');if(!form.reportValidity())return;button.disabled=true;try{await api('polls/create',{title:form.elements.title.value,closesOn:form.elements.closesOn.value,options:Array.from(form.querySelectorAll('[name=candidate]'),input=>input.value)});form.reset();$('#poll-date-options').replaceChildren();addPollDate();addPollDate();form.closest('details').open=false;await loadPolls();}finally{button.disabled=false;}});
async function loadAdminLeave(){const owner=state?.me.id,calendar=state?.calendarId,sequence=++planningSequence,data=await api('planning');if(!state?.me.admin||calendar!==state.calendarId||owner!==state.me.id||sequence!==planningSequence)return;const list=$('#admin-leave-items'),admins=$('#admin-availability');list.replaceChildren();admins.replaceChildren();for(const admin of data.admins)admins.append(element('p',admin.name+' · '+(admin.away?tr('휴가 · 연락 제외'):tr('연락 가능'))));
  for(const leave of data.leaves||[]){const card=element('article',undefined,'planning-card');card.append(element('strong',leave.name+(leave.owner===state.me.id?tr(' · 나'):'')),element('p',leave.start+' ~ '+leave.end));if(leave.owner===state.me.id)card.append(planningButton(tr('휴가 해제'),async()=>{await api('admin-leave/remove',{id:leave.id});await loadAdminLeave();await refreshChat();}));list.append(card);}if(!list.children.length)list.append(element('p',tr('등록된 관리자 휴가가 없습니다.'),'muted'));
}
$('#open-admin-leave').onclick=run(async()=>{$('#admin-leave-dialog').showModal();await loadAdminLeave();});$('#close-admin-leave').onclick=()=>{$('#admin-leave-dialog').close();planningSequence++;};$('#admin-leave-form').onsubmit=run(async()=>{const form=$('#admin-leave-form'),button=form.querySelector('[type=submit]');if(!form.reportValidity())return;button.disabled=true;try{await api('admin-leave/add',Object.fromEntries(new FormData(form)));form.reset();await loadAdminLeave();await refreshChat();toast(tr('휴가 기간 동안 새 대화와 변경 알림을 받지 않습니다.'));}finally{button.disabled=false;}});
// Local drafts are separated by calendar and account. No PIN/password is stored.
const draftFields=['category','phase','unitName','title','startDate','endDate','startTime','endTime','rangeId','location','memo','reason'];
function draftStore(){return state?.demo?sessionStorage:localStorage;}
function draftKey(){return state?'yunseul-event-drafts:v1:'+state.calendarId+':'+state.me.id:'';}
function readDrafts(){try{const data=JSON.parse(draftStore().getItem(draftKey())||'{}');return data&&typeof data==='object'&&!Array.isArray(data)?data:{};}catch{return {};}}
function writeDrafts(data){draftStore().setItem(draftKey(),JSON.stringify(data));}
function prepareDraft(event,editable){clearTimeout(draftTimer);draftDirty=false;draftContext=editable?{calendar:state.calendarId,user:state.me.id,id:event?.id||'new',version:event?.version||''}:null;$('#event-draft-tools').hidden=!editable;showDraftState();}
function showDraftState(message){if(!draftContext)return;const draft=readDrafts()[draftContext.id];$('#event-draft-status').textContent=message||(draft?tr('이 일정의 임시 저장이 있습니다. ')+new Date(draft.at).toLocaleString(uiLocale):tr('작성 내용은 이 브라우저에 자동으로 임시 저장됩니다.'));$('#restore-event-draft').hidden=$('#discard-event-draft').hidden=!draft;}
function saveEventDraft(){if(!state||!draftDirty||!draftContext||draftContext.user!==state.me.id||draftContext.calendar!==state.calendarId||$('#save-event').hidden)return;const form=$('#event-form'),fields={};for(const name of draftFields)fields[name]=form.elements[name]?.value||'';fields.useTimes=form.elements.useTimes.checked;const drafts=readDrafts();drafts[draftContext.id]={...drafts[draftContext.id],fields,at:new Date().toISOString(),version:draftContext.version};const entries=Object.entries(drafts).sort((a,b)=>b[1].at.localeCompare(a[1].at)).slice(0,10);try{writeDrafts(Object.fromEntries(entries));draftDirty=false;showDraftState(tr('이 브라우저에 임시 저장됨 · ')+new Date().toLocaleTimeString(uiLocale));}catch{showDraftState(tr('브라우저 저장 공간을 사용할 수 없어 임시 저장하지 못했습니다.'));}}
$('#event-form').addEventListener('input',()=>{draftDirty=true;clearTimeout(draftTimer);draftTimer=setTimeout(saveEventDraft,350);});$('#event-form').addEventListener('change',()=>{draftDirty=true;clearTimeout(draftTimer);draftTimer=setTimeout(saveEventDraft,350);});
$('#restore-event-draft').onclick=run(()=>{const draft=readDrafts()[draftContext?.id];if(!draft)return;if(draft.version!==draftContext.version)throw new Error(tr('원본 일정이 변경되어 이전 임시 저장을 적용할 수 없습니다. 내용을 확인한 뒤 다시 작성해 주세요.'));const form=$('#event-form');for(const name of draftFields)if(form.elements[name])form.elements[name].value=draft.fields[name]||'';form.elements.useTimes.checked=!!draft.fields.useTimes;updateRangeVisibility();showDraftState(tr('임시 저장을 불러왔습니다. 일정 저장을 눌러야 서버에 등록됩니다.'));});
function clearEventDraft(){pendingEventSubmission=null;clearTimeout(draftTimer);draftDirty=false;if(!draftContext)return;const drafts=readDrafts();delete drafts[draftContext.id];try{writeDrafts(drafts);}catch{}showDraftState(tr('임시 저장이 삭제되었습니다.'));}
$('#discard-event-draft').onclick=()=>clearEventDraft();$('#open-event-drafts').onclick=run(()=>{const drafts=Object.entries(readDrafts()).sort((a,b)=>b[1].at.localeCompare(a[1].at));if(!drafts.length)return toast(tr('이 브라우저에 저장된 일정 초안이 없습니다.'));const [id,draft]=drafts[0],event=id==='new'?null:state.events.find(item=>item.id===id);if(id!=='new'&&!event)throw new Error(tr('원본 일정이 삭제되었거나 접근할 수 없습니다.'));openEvent(event);$('#restore-event-draft').click();});

$('#event-dialog').addEventListener('close',saveEventDraft);window.addEventListener('pagehide',saveEventDraft);

function rememberEventSubmission(payload){
  const fingerprint=JSON.stringify(payload),drafts=readDrafts(),stored=drafts[draftContext?.id||'new'],scope=draftKey()+':'+(draftContext?.id||'new');
  const clientId=pendingEventSubmission?.scope===scope&&pendingEventSubmission.fingerprint===fingerprint?pendingEventSubmission.clientId:stored?.submission?.fingerprint===fingerprint?stored.submission.clientId:crypto.randomUUID();
  pendingEventSubmission={scope,fingerprint,clientId};
  draftDirty=true;saveEventDraft();const updated=readDrafts(),key=draftContext?.id||'new';
  if(updated[key]){updated[key].submission={fingerprint,clientId};try{writeDrafts(updated);}catch{/* Current tab still retains the form after a failure. */}}
  return clientId;
}
