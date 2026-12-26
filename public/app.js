const $ = s => document.querySelector(s);
let mode = 'login', state, month = new Date(), loading = false, sessionEpoch=0, refreshSequence=0;
const pendingActions=new WeakSet();
month.setDate(1);
const tabId = crypto.randomUUID();
let inviteRefreshing=false;
let presenceBusy = false, rangesDirty = false, settingsDirty=false, settingsSaving=false;
let activeNoticeId=null, noticePaused=false, nextNoticeAt=Date.now()+5000, noticeTransitionTimer;
function toast(message) { $('#toast').textContent = message; $('#toast').hidden = false; clearTimeout(toast.timer); toast.timer = setTimeout(() => $('#toast').hidden = true, 5000); }
function setConnectionState(connected){const banner=$('#connection-status');if(banner)banner.hidden=connected;}
async function api(path, body) {
  const epoch=sessionEpoch,controller=new AbortController(),timer=setTimeout(()=>controller.abort(),path.startsWith('backups')?120000:20000);
  try{
    const response=await fetch('/api/'+path,body===undefined?{signal:controller.signal}:{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body),signal:controller.signal});
    if(epoch!==sessionEpoch){const error=new Error(tr('접속 상태가 변경되었습니다.'));error.stale=true;throw error;}
    let data;try{data=await response.json();}catch{throw new Error(tr('서버 응답을 확인할 수 없습니다. 입력 내용을 확인한 뒤 다시 시도해 주세요.'));}
    if(epoch!==sessionEpoch){const error=new Error(tr('접속 상태가 변경되었습니다.'));error.stale=true;throw error;}
    setConnectionState(true);
    if(!response.ok){if(response.status===401)showAuth();throw new Error(serverMessage(data.error)||tr('요청에 실패했습니다.'));}return data;
  }catch(error){
    if(error.name==='AbortError'||error instanceof TypeError){setConnectionState(false);throw new Error(body===undefined?tr('연결을 확인하지 못했습니다. 잠시 후 새로고침해 주세요.'):tr('저장 결과를 확인하지 못했습니다. 입력 내용은 그대로 두고, 연결 복구 후 다시 저장해 주세요.'));}throw error;
  }finally{clearTimeout(timer);}
}
function clearPrivateView(){
  for(const selector of ['#grid','#event-list','#recent-notices','#notice-history','#unit-search-results','#unit-search-members','#admin-availability','#schedule-history','#unit-status-list','#confirmed-report-list','#change-request-list','#my-request-list','#member-pin-list','#backup-list','#pending-members','#notice-writers','#online-members','#event-unit-options','#event-range-options','#pin-code-expiry']){const node=$(selector);if(node){node.replaceChildren();delete node.dataset.displayKey;}}
  for(const selector of ['#event-form','#contact-form','#notice-form','#notice-edit-form','#pin-change-form','#pin-enroll-form','#backup-restore-form','#unit-search-form','#operating-settings-form','#roster-form'])$(selector)?.reset();
  for(const selector of ['#invite-code','#notice-text','#issued-pin-code','#unit-roster'])if($(selector))$(selector).value='';
  if($('#pin-code-result'))$('#pin-code-result').hidden=true;
  for(const selector of ['#auth-form [name=password]','#auth-form [name=pin]'])if($(selector))$(selector).value='';
  $('#calendar-name').textContent='';$('#summary').textContent='';$('#summary').removeAttribute('aria-label');
}
function showAuth(){
  if(typeof saveEventDraft==='function')saveEventDraft();sessionEpoch++;refreshSequence++;
  if(typeof resetPlanning==='function')resetPlanning();if(typeof resetOperations==='function')resetOperations();
  document.querySelectorAll('dialog[open]').forEach(dialog=>dialog.close());state=null;
  if(typeof resetChat==='function')resetChat();clearPrivateView();
  for(const selector of ['#open-alerts','#open-management','#open-calendar','#open-chat','#open-notices','#open-unit-search','#open-report'])if($(selector))$(selector).hidden=true;
  document.body.dataset.page='auth';activeNoticeId=null;noticePaused=false;rangesDirty=false;settingsDirty=false;
  $('#auth').hidden=false;$('#auth-status').hidden=true;$('#workspace').hidden=true;$('#account').replaceChildren();
}
function run(fn){return async event=>{
  if(event)event.preventDefault();const target=event?.currentTarget,guard=target&&['FORM','BUTTON'].includes(target.tagName)?target:null;
  if(guard&&pendingActions.has(guard))return;
  const buttons=guard?.tagName==='FORM'?Array.from(guard.querySelectorAll('button[type="submit"],input[type="submit"]')):guard?.tagName==='BUTTON'?[guard]:[];
  const previous=buttons.map(button=>button.disabled);if(guard){pendingActions.add(guard);guard.setAttribute('aria-busy','true');}buttons.forEach(button=>button.disabled=true);
  document.querySelectorAll('.dialog-error').forEach(el=>el.remove());
  try{await fn(event);}catch(error){if(error.stale)return;const dialog=Array.from(document.querySelectorAll('dialog[open]')).filter(item=>item.matches(':modal')).at(-1);if(dialog){const note=element('p',error.message,'dialog-error');note.setAttribute('role','alert');(dialog.id==='event-dialog'?dialog.querySelector('.event-form-body'):dialog).append(note);note.scrollIntoView({block:'nearest'});}toast(error.message);}
  finally{buttons.forEach((button,index)=>button.disabled=previous[index]);if(guard){pendingActions.delete(guard);guard.removeAttribute('aria-busy');}}
};}
window.addEventListener('offline',()=>setConnectionState(false));
window.addEventListener('online',()=>{if(state)refresh().catch(()=>setConnectionState(false));});

function element(tag, text, className) { const el=document.createElement(tag); if(text!==undefined)el.textContent=text;if(className)el.className=className;return el; }
function overlaps(a,b) { return a.id!==b.id && a.start<b.end && a.end>b.start; }
function conflict(e) { return state.events.some(other=>shootingConflict(e,other)); }
function activeEvent(e){return e.phase!=='CANCELLED';}
function shootingConflict(a,b){return a.id!==b.id&&a.owner!==b.owner&&activeEvent(a)&&activeEvent(b)&&a.category==='SHOOTING'&&b.category==='SHOOTING'&&a.start.slice(0,10)<=(b.endDate||b.end.slice(0,10))&&b.start.slice(0,10)<=(a.endDate||a.end.slice(0,10));}
// 한국천문연구원 달력자료 및 우주항공청 2027년 월력요항(2026-10-19 확인).
const KOREAN_HOLIDAYS={"2026":{"01-01":"신정","02-16":"설날 연휴","02-17":"설날","02-18":"설날 연휴","03-01":"삼일절","03-02":"대체공휴일(삼일절)","05-01":"노동절","05-05":"어린이날","05-24":"부처님오신날","05-25":"대체공휴일(부처님오신날)","06-03":"전국동시지방선거","06-06":"현충일","07-17":"제헌절","08-15":"광복절","08-17":"대체공휴일(광복절)","09-24":"추석 연휴","09-25":"추석","09-26":"추석 연휴","10-03":"개천절","10-05":"대체공휴일(개천절)","10-09":"한글날","12-25":"성탄절"},"2027":{"01-01":"신정","02-06":"설날 연휴","02-07":"설날","02-08":"설날 연휴","02-09":"대체공휴일(설날)","03-01":"삼일절","05-01":"노동절","05-03":"대체공휴일(노동절)","05-05":"어린이날","05-13":"부처님오신날","06-06":"현충일","07-17":"제헌절","07-19":"대체공휴일(제헌절)","08-15":"광복절","08-16":"대체공휴일(광복절)","09-14":"추석 연휴","09-15":"추석","09-16":"추석 연휴","10-03":"개천절","10-04":"대체공휴일(개천절)","10-09":"한글날","10-11":"대체공휴일(한글날)","12-25":"성탄절","12-27":"대체공휴일(성탄절)"}};
function holidayName(key) {return tr(KOREAN_HOLIDAYS[key.slice(0,4)]?.[key.slice(5)]||"");}
function dateKey(d) { return `${d.getFullYear()}-${String(d.getMonth()+1).padStart(2,'0')}-${String(d.getDate()).padStart(2,'0')}`; }
function onDay(e,key) { return e.start.slice(0,10)<=key && e.end>key+'T00:00'; }
// 날짜 칸의 상태는 필터와 관계없이 캘린더 전체 일정으로 계산한다.
function dayStatus(events,key) {
  const daily=events.filter(e=>activeEvent(e)&&onDay(e,key));
  const owners=new Set(daily.filter(e=>e.category!=='OTHER').map(e=>e.owner));
  return owners.size>1?'conflict':owners.size?'scheduled':daily.length?'other':'empty';
}
function visible() { return state.events.filter(e=>!$('#mine').checked || e.owner===state.me.id).sort((a,b)=>a.start.localeCompare(b.start)); }
function renderPresence(members) {
  const list=$('#online-members'),scrollTop=list.scrollTop;
  $('#online-count').textContent = msg`${members.length}명`;
  $('#online-members').replaceChildren();
  for (const member of members) {
    const row = element('li', undefined, 'online-member');
    const peer=typeof chatPeers==='undefined'?null:chatPeers.find(p=>p.id===member.id),name=peer?.alias||member.name;
    const avatar = element('span', Array.from(name)[0], 'member-avatar');
    avatar.setAttribute('aria-hidden', 'true');
    const info = element('div', undefined, 'member-info');
    info.append(element('strong', name), element('span', (member.admin ? tr('관리자') : tr('참여자')), 'muted'));
    if(peer?.memo){const memo=element('small',peer.memo,'presence-memo');memo.title=peer.memo;info.append(memo);}
    if(member.id===state.me.id)info.append(element('small',tr('나'),'self-badge'));
    const profile=element(member.id===state.me.id?'div':'button',undefined,'presence-profile');profile.append(avatar,info);
    if(member.id!==state.me.id){profile.type='button';profile.setAttribute('aria-label',name+tr('님 프로필'));profile.onclick=run(()=>openProfile(member.id));}
    row.append(profile,element('span',tr('접속 중'),'online-dot'));
    $('#online-members').append(row);
  }
  if (!members.length) $('#online-members').append(element('li', tr('현재 접속 중인 참여자가 없습니다.'), 'muted'));
  list.scrollTop=scrollTop;
  $('#presence-status').textContent = tr('5초마다 갱신 · 목록 안에서 스크롤하여 전체 인원 확인');
}
async function heartbeat() {
  if (!state || presenceBusy) return;
  presenceBusy = true;
  const calendarCode = state.code;
  try {
    const data = await api('presence', {tabId});
    if (state && state.code === calendarCode) { state.onlineMembers = data.onlineMembers; renderPresence(data.onlineMembers); }
  } catch (e) {
    if (state) $('#presence-status').textContent = tr('접속 상태를 갱신하지 못했어요. 다시 연결하는 중입니다.');
  } finally { presenceBusy = false; }
}
function validateCalendarSettings() {
  const unit=$('#settings-unit'),date=$('#settings-date'),endDate=$('#settings-end-date'),select=$('#range-settings-select');
  const rows=Array.from($('#range-rows').children);
  endDate.min=date.value;const reversed=!!date.value&&!!endDate.value&&endDate.value<date.value;$('#settings-period-error').hidden=!reversed;
  const valid=!!unit.value&&!!date.value&&date.validity.valid&&!!endDate.value&&endDate.validity.valid&&!reversed&&!!select.value&&rows.every(row=>row.querySelector('.range-name-input').value.trim()&&row.querySelector('.range-code-input').value.trim());
  $('#settings-save').disabled=settingsSaving||!valid;
  return valid;
}
function restoreCalendarSettings() {
  const settings=state.settings||{};
  if(!settingsDirty){
    if(settings.unitName&&!Array.from($('#settings-unit').options).some(option=>option.value===settings.unitName)){const option=element('option',settings.unitName);option.value=settings.unitName;$('#settings-unit').append(option);}
    $('#settings-unit').value=settings.unitName||'';$('#settings-date').value=settings.date||'';$('#settings-end-date').value=settings.endDate||'';
  }
  validateCalendarSettings();
}
function nextRangeCode() {
  const used=new Set(Array.from(document.querySelectorAll('.range-code-input')).map(input=>input.value));
  return Array.from({length:26},(_,i)=>String.fromCharCode(65+i)).find(code=>!used.has(code));
}
function rangeRow(range={id:'',code:'',name:''}) {
  const row=element('div',undefined,'range-row'); row.dataset.id=range.id;row.dataset.rowKey=range.id||crypto.randomUUID();
  const code=element('input');code.type='hidden';code.value=range.code||nextRangeCode();code.className='range-code-input';
  const name=element('input');name.value=range.name;name.maxLength=60;name.placeholder=tr('A 사격장');name.required=true;name.className='range-name-input';name.setAttribute('aria-label',tr('사격장 이름'));
  const remove=element('button',tr('삭제'));remove.type='button';remove.setAttribute('aria-label',(range.code||tr('새'))+tr(' 사격장 삭제'));
  remove.onclick=()=>{row.remove();rangesDirty=true;settingsDirty=true;updateRangeEditor();};row.oninput=()=>{rangesDirty=true;settingsDirty=true;updateRangeEditor(row.dataset.rowKey);};row.append(code,name,remove);return row;
}
function updateRangeEditor(preferred) {
  const select=$('#range-settings-select'), selected=preferred||select.value;
  const rows=Array.from($('#range-rows').children);
  const placeholder=element('option',tr('선택하세요.'));placeholder.value='';select.replaceChildren(placeholder);
  for(const row of rows) {
    const code=row.querySelector('.range-code-input').value.trim(),name=row.querySelector('.range-name-input').value.trim();
    const option=element('option',name||tr('새 사격장'));option.value=row.dataset.rowKey;select.append(option);
  }
  select.value=rows.some(row=>row.dataset.rowKey===selected)?selected:'';
  select.disabled=!rows.length;$('#range-editor-empty').hidden=!!rows.length;
  $('.range-edit-labels').hidden=!select.value;
  $('.range-edit-box').hidden=!select.value;
  if(select.value)$('#range-selection-error').hidden=true;
  for(const row of rows) {
    const active=row.dataset.rowKey===select.value;row.hidden=!active;
    row.querySelectorAll('input').forEach(input=>{input.required=active&&input.type!=='hidden';input.disabled=!active;});
  }
  validateCalendarSettings();
}
function renderRanges() {
  $('#sidebar-range-guide').hidden=state.me.admin;
  const select=$('#sidebar-range-select'), selected=select.value;
  const placeholder=element('option',state.ranges.length?tr('사격장을 선택하세요'):tr('등록된 사격장이 없습니다.'));placeholder.value='';
  select.replaceChildren(placeholder);
  for(const range of state.ranges){const option=element('option',range.code+' · '+range.name);option.value=range.id;select.append(option);}
  select.value=state.ranges.some(range=>range.id===selected)?selected:'';
  select.disabled=state.closed||!state.ranges.length;
  $('#range-quick-add').disabled=state.closed||!select.value;
  $('#sidebar-range-help').textContent=state.closed?tr('일정 입력이 마감되었습니다.'):state.ranges.length?tr('사격장을 선택하고 일정을 등록하세요.'):tr('관리자가 캘린더 설정에서 사격장을 추가할 수 있습니다.');
  if(!rangesDirty) {$('#range-rows').replaceChildren(...state.ranges.map(rangeRow));updateRangeEditor(!settingsDirty?(state.settings?.rangeId||undefined):undefined);}
}
function updateRangeVisibility() {
  const shooting=$('#event-form').elements.category.value==='SHOOTING';
  $('#event-range-label').hidden=!shooting;
  const form=$('#event-form'),editable=!form.elements.category.disabled;
  $('#event-unit-label').hidden=!shooting;form.elements.unitName.required=shooting;form.elements.unitName.disabled=!shooting||!editable;
  $('#event-location-label').hidden=shooting;form.elements.location.disabled=shooting||!editable;
  $('#event-time-settings').hidden=shooting;form.elements.useTimes.disabled=shooting||!editable;
  const timed=!shooting&&form.elements.useTimes.checked;$('#event-time-fields').hidden=!timed;
  for(const name of ['startTime','endTime']){form.elements[name].disabled=!timed||!editable;form.elements[name].required=timed;}

  document.querySelectorAll('[name=rangeId]').forEach(input=>{input.required=shooting;input.disabled=!shooting || $('#event-form').elements.category.disabled;});
  $('#range-help').textContent=state.ranges.length?tr('사격장 코드는 날짜 칸에도 표시됩니다.'):tr('관리자가 캘린더 설정에서 사격장을 먼저 등록해 주세요.');
}
function renderApplicants() {
  const pending=state.pendingMembers||[];
  $('#approval-button').hidden=!state.me.admin;
  $('#approval-button').textContent=msg`승인 확인(${pending.length}명)`;
  $('#approval-button').classList.toggle('has-pending',pending.length>0);
  if(!state.me.admin)$('#approval-dialog').close();
  $('#pending-count').textContent=msg`(${pending.length}명)`;$('#pending-members').replaceChildren();
  if(!pending.length)$('#pending-members').append(element('p',tr('승인 대기 중인 신청이 없습니다.'),'muted'));
  for(const member of pending) {
    const row=element('div',undefined,'applicant-row');row.append(element('strong',member.name));
    for(const [action,label] of [['approve',tr('승인')],['reject',tr('거절')]]) {
      const button=element('button',label,action==='approve'?'primary':'');button.type='button';
      button.onclick=run(async()=>{button.disabled=true;try{await api('member-approval',{id:member.id,action});await refresh();toast(action==='approve'?tr('관계자의 참여를 승인했습니다.'):tr('참여 신청을 거절했습니다.'));}finally{button.disabled=false;}});row.append(button);
    }$('#pending-members').append(row);
  }
}
function renderNoticeWriters() {
  $('#notice-writers').replaceChildren();
  if(!(state.managedMembers||[]).length)$('#notice-writers').append(element('p',tr('관계자의 참여를 승인하면 여기서 공지 작성자를 지정할 수 있습니다.'),'muted'));
  for(const member of state.managedMembers||[]) {
    const label=element('label',undefined,'notice-writer-row');const checkbox=element('input');checkbox.type='checkbox';checkbox.checked=member.noticeWriter;checkbox.setAttribute('aria-label',member.name+tr(' 공지 작성 권한'));
    checkbox.onchange=run(async()=>{checkbox.disabled=true;try{await api('member-permissions',{id:member.id,noticeWriter:checkbox.checked});await refresh();toast(tr('공지 작성 권한을 변경했습니다.'));}catch(e){checkbox.checked=!checkbox.checked;throw e;}finally{checkbox.disabled=false;}});
    label.append(checkbox,element('span',member.name),element('small',member.noticeWriter?tr('공지 작성 가능'):tr('읽기만 가능'),'muted'));$('#notice-writers').append(label);
  }
}
function openNoticeEdit(notice) {
  if(!state.me.canPostNotice)return;
  const form=$('#notice-edit-form');
  form.elements.id.value=notice.id;form.elements.version.value=notice.version;form.elements.notice.value=notice.body;form.elements.urgent.checked=!!notice.urgent;
  $('#notice-edit-dialog').showModal();
}
function noticeEditButton(notice) {
  const button=element('button',tr('수정'),'notice-edit-button');button.type='button';button.setAttribute('aria-label',tr('공지 수정'));button.onclick=()=>openNoticeEdit(notice);return button;
}
function formatNoticeTime(iso) {
  if(!iso)return tr('등록 시각 미기록');
  const parts=new Intl.DateTimeFormat(uiLocale,{timeZone:'Asia/Seoul',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hourCycle:'h23'}).formatToParts(new Date(iso));
  const value=type=>parts.find(part=>part.type===type).value;
  return msg`${value('year')}년 ${value('month')}월 ${value('day')}일 ${value('hour')}시 ${value('minute')}분`;
}
function noticeBody(notice,className) {
  const body=element('p',undefined,className);
  if(notice.urgent)body.append(element('strong',tr('<긴급>'),'urgent-notice-label'));
  body.append(element('span',notice.body));return body;
}
function noticePayload(form) {
  return {...Object.fromEntries(new FormData(form)),urgent:form.elements.urgent.checked};
}
function noticeMeta(notice) {
  return notice.authorName+' · '+(notice.createdAt?tr('등록 ')+formatNoticeTime(notice.createdAt):tr('등록 시각 미기록'));
}
function renderNoticeHistory() {
  const signature=JSON.stringify([state.notices,state.me.canPostNotice]);
  if($('#notice-history').dataset.signature===signature)return;
  $('#notice-history').dataset.signature=signature;
  $('#notice-history').replaceChildren();
  for(const notice of state.notices||[]) {
    const article=element('article',undefined,'notice-history-item');article.dataset.noticeId=notice.id;
    const header=element('div',undefined,'notice-history-head');header.append(element('p',noticeMeta(notice),'muted'));if(state.me.canPostNotice)header.append(noticeEditButton(notice));
    article.append(header,noticeBody(notice,'notice-history-body'));
    if(notice.updatedAt)article.append(element('p',notice.updatedBy+tr(' · 마지막 수정 ')+formatNoticeTime(notice.updatedAt),'muted notice-updated'));
    if(notice.revisions?.length){const details=element('details',undefined,'notice-revisions');details.append(element('summary',msg`수정 이력 (${notice.revisions.length})`));for(const revision of notice.revisions){const entry=element('div');entry.append(element('p',revision.replacedBy+' · '+formatNoticeTime(revision.replacedAt)+tr(' 수정 전'),'muted'),noticeBody(revision,'notice-history-body'));details.append(entry);}article.append(details);}
    $('#notice-history').append(article);
  }
  if(!(state.notices||[]).length)$('#notice-history').append(element('p',tr('아직 등록된 공지가 없습니다.'),'muted'));
}
function openNotices(selectedId) {
  showPage('/notices');
  if(selectedId)Array.from($('#notice-history').children).find(item=>item.dataset.noticeId===selectedId)?.scrollIntoView({block:'nearest'});
}
function showPage(path,push=true){
  if(!state)return;
  path=['/notices','/chat'].includes(path)?path:'/';
  if(push&&location.pathname!==path)history.pushState({},'',path);
  const previousPage=document.body.dataset.page;
  document.body.dataset.page=path==='/'?'calendar':path.slice(1);
  $('#workspace').hidden=path!=='/';
  for(const [route,id] of [['/notices','#notice-dialog'],['/chat','#chat-dialog']]){
    const panel=$(id);
    if(route!==path&&panel.open)panel.close();
    if(route===path){if(route==='/notices')renderNoticeHistory();if(!panel.open)panel.show();}
  }
  if(previousPage!==document.body.dataset.page)window.scrollTo(0,0);
  document.title=(path==='/notices'?tr('공지사항 · '):path==='/chat'?tr('대화방 · '):'')+state.calendarName+' · Yunseul';
  for(const [route,id] of [['/','#open-calendar'],['/notices','#open-notices'],['/chat','#open-chat']]){if(route===path)$(id).setAttribute('aria-current','page');else $(id).removeAttribute('aria-current');}
}
window.addEventListener('popstate',()=>{if(!state)return;if(location.pathname==='/chat')openChat().catch(e=>toast(e.message));else showPage(location.pathname,false);});
function renderNotices(animate=false) {
  const notices=state.notices||[],stage=$('#recent-notices');
  $('#all-notices').textContent=msg`전체 보기 (${notices.length})`;$('#write-notice').hidden=!state.me.canPostNotice;
  let index=notices.findIndex(notice=>notice.id===activeNoticeId);if(index<0)index=0;
  const notice=notices[index];activeNoticeId=notice?.id||null;
  $('#notice-carousel-controls').hidden=notices.length<2;
  $('#notice-position').textContent=msg`${index+1} / ${notices.length} · 5초 자동 전환`;
  $('#notice-pause').textContent=noticePaused?tr('자동 재생'):tr('일시정지');
  $('#notice-pause').setAttribute('aria-pressed',String(noticePaused));
  const signature=JSON.stringify([state.calendarId,state.me.id,state.me.canPostNotice,index,notice?.id,notice?.body,notice?.urgent,notice?.authorName,notice?.createdAt,notice?.updatedAt,notice?.updatedBy]);
  // Polling and pause toggles should not rebuild or flash unchanged content.
  if(stage.dataset.displayKey===signature)return;
  const previous=animate&&!stage.querySelector('.notice-page-out')?stage.querySelector('.notice-summary')?.cloneNode(true):null;
  const previousHeight=animate?stage.getBoundingClientRect().height:0;
  clearTimeout(noticeTransitionTimer);stage.replaceChildren();stage.dataset.displayKey=signature;
  if(notice) {
    const row=element('div',undefined,'notice-summary');row.dataset.noticeId=notice.id;const open=element('button',undefined,'notice-open');open.type='button';
    const meta=element('div',undefined,'notice-summary-meta');meta.append(element('span',index===0?tr('최근 공지'):tr('공지'),'notice-tag'),element('small',noticeMeta(notice),'muted'));
    open.append(meta,noticeBody(notice,'notice-summary-body'));if(notice.updatedAt)open.append(element('small',tr('마지막 수정 ')+formatNoticeTime(notice.updatedAt)+' · '+notice.updatedBy,'muted'));open.onclick=()=>openNotices(notice.id);row.append(open);if(state.me.canPostNotice)row.append(noticeEditButton(notice));stage.append(row);
  }
  if(!notices.length)stage.append(element('p',tr('아직 등록된 공지가 없습니다.'),'muted'));
  if(previous && notice && previous.dataset.noticeId!==notice.id && !window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
    const incoming=stage.querySelector('.notice-summary');
    stage.style.minHeight=Math.ceil(Math.max(previousHeight,incoming.getBoundingClientRect().height))+'px';
    previous.className='notice-summary notice-page-out';previous.setAttribute('aria-hidden','true');previous.inert=true;
    incoming.classList.add('notice-page-in');stage.append(previous);
    const cleanup=()=>{previous.remove();incoming.classList.remove('notice-page-in');};
    previous.addEventListener('animationend',cleanup,{once:true});noticeTransitionTimer=setTimeout(cleanup,400);
  }
}
window.addEventListener('resize',()=>{$('#recent-notices').style.minHeight='';});

function advanceNotice(step) {
  const notices=state?.notices||[];if(notices.length<2)return;
  const index=Math.max(0,notices.findIndex(notice=>notice.id===activeNoticeId));
  activeNoticeId=notices[(index+step+notices.length)%notices.length].id;
  nextNoticeAt=Date.now()+5000;renderNotices(true);
}
function rotateNotice() {
  const now=Date.now();
  if(!state || noticePaused || document.querySelector('dialog[open]')) {nextNoticeAt=now+5000;return;}
  if(now>=nextNoticeAt){advanceNotice(1);nextNoticeAt=now+5000;}
}
function render() {
  
  $('#auth').hidden=true; $('#workspace').hidden=false;
  $('#calendar-name').textContent=state.calendarName;
  document.title=state.calendarName+' · Yunseul';$('#open-calendar').hidden=false;$('#open-chat').hidden=false;$('#open-notices').hidden=false;$('#open-unit-search').hidden=!state.me.admin;$('#open-report').hidden=!state.me.admin;
  renderPresence(state.onlineMembers || []);
  renderRanges();
  restoreCalendarSettings();
  renderApplicants();
  renderNoticeWriters();
  $('#summary').textContent=msg`${state.settings?.unitName?state.settings.unitName+' · ':''}${state.memberCount} / 100명 참여${state.closed?tr(' · 입력 마감'):''}${state.deadline?tr(' · 마감 ')+state.deadline.replace('T',' '):''}`;
  $('#summary').setAttribute('aria-label',tr('참여자 목록 보기, ')+state.memberCount+tr('명 참여'));
  $('#account').replaceChildren(element('span',state.me.name));const logout=element('button',tr('로그아웃'));logout.onclick=run(async()=>{await api('logout',{});showAuth();});$('#account').append(logout);
  renderNotices();renderAutoReport();if(typeof renderFeatures==='function')renderFeatures();
  if($('#invite-code').value!==state.code)$('#invite-copy-status').hidden=true;$('#invite-code').value=state.code; renderInviteExpiry(); $('#add').disabled=state.closed;
  $('#admin').hidden=!state.me.admin;
  $('#notice-editor').hidden=!state.me.canPostNotice;
  $('#settings-stack').hidden=!state.me.admin&&!state.me.canPostNotice;


  $('#report-status').textContent=state.reportReady?tr('마감 보고서가 서버에 자동 저장되었습니다.'):tr('현재 일정을 언제든 내려받을 수 있습니다. 마감 보고서는 서버 실행 중 생성됩니다.');
  $('#month').textContent=msg`${month.getFullYear()}년 ${month.getMonth()+1}월`;
  $('#holiday-status').hidden=!!KOREAN_HOLIDAYS[month.getFullYear()];
  $('#holiday-status').textContent=tr('이 연도의 공휴일 정보는 아직 등록되지 않았습니다. 주말만 빨간색으로 표시합니다.');
  const grid=$('#grid');grid.replaceChildren(); const start=new Date(month);start.setDate(1-start.getDay());
  const days=Math.ceil((month.getDay()+new Date(month.getFullYear(),month.getMonth()+1,0).getDate())/7)*7;
  document.querySelector('.calendar-sidebar').style.setProperty('--calendar-rows',String(days/7));
  const events=visible(); const today=new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Seoul'}).format(new Date());
  for(let i=0;i<days;i++) { const day=new Date(start);day.setDate(day.getDate()+i);const key=dateKey(day);
    const status=dayStatus(state.events,key), holiday=holidayName(key), restDay=day.getDay()===0||day.getDay()===6||!!holiday;
    const hasOther=state.events.some(e=>activeEvent(e)&&onDay(e,key)&&e.category==='OTHER');
    const cell=element('div',undefined,'day'+(day.getMonth()!==month.getMonth()?' outside':'')+(key===today?' current':'')+(status==='empty'?'':' day-'+status)+(hasOther&&status!=='other'?' has-other':'')+(restDay?' rest-day':''));
    cell.dataset.date=key;
    cell.setAttribute('aria-label',key+(holiday?' · '+holiday:'')+(status==='conflict'?tr(' · 다른 참여자와 사격 날짜 중복'):status==='scheduled'?tr(' · 사격 일정 있음'):status==='other'?tr(' · 회의·기타 일정 있음'):'')+(hasOther&&status!=='other'?tr(' · 회의·기타 일정 있음'):''));
    const label=element('button',String(day.getDate()),'day-number');label.setAttribute('aria-label',key+tr(' 일정 추가'));label.disabled=state.closed;label.onclick=()=>openEvent(null,key);cell.append(label);
    if(holiday){label.title=holiday;cell.append(element('span',holiday,'holiday-name'));}
    if(status!=='empty')cell.append(element('span',status==='conflict'?tr('사격 날짜 중복'):status==='other'?tr('회의·기타'):tr('사격 예정'),'day-status'));
    if(hasOther&&status!=='other')cell.append(element('span',tr('회의·기타 포함'),'other-day-status'));
    const daily=events.filter(e=>onDay(e,key));for(const e of daily.slice(0,3)) {const chip=element('button',(conflict(e)?'↔ ':'')+(e.rangeCode?'['+e.rangeCode+'] ':'')+e.title,'event-chip '+(e.owner===state.me.id?'own':'other')+(e.category==='OTHER'?' category-other':'')+(!activeEvent(e)?' event-cancelled':''));chip.textContent=(e.phase==='CANCELLED'?tr('[취소] '):'')+chip.textContent;chip.title=(e.unitName?e.unitName+' · ':'')+e.ownerName+(e.rangeName?' · '+e.rangeCode+' → '+e.rangeName:'')+' · '+e.start.replace('T',' ');chip.onclick=()=>openEvent(e);cell.append(chip);}
    if(daily.length>3){const more=element('button',msg`+${daily.length-3}개 더 보기`,'more');more.onclick=()=>renderList(daily,msg`${key} 일정`);cell.append(more);}grid.append(cell);
  }
  const nextMonth=new Date(month.getFullYear(),month.getMonth()+1,1);
  renderList(events.filter(e=>e.start<dateKey(nextMonth)+'T00:00' && e.end>dateKey(month)+'T00:00'),tr('이번 달 일정'));
  if(typeof renderPlanning==='function')renderPlanning();
}
function renderList(events,title) {
  const list=$('#event-list'),view=dateKey(month)+':'+title+':'+$('#mine').checked,scrollTop=list.dataset.view===view?list.scrollTop:0;
  list.dataset.view=view;$('#list-title').textContent=title;list.replaceChildren();
  if(!events.length)$('#event-list').append(element('p',tr('등록된 일정이 없습니다. 날짜를 눌러 첫 일정을 추가해 보세요.'),'muted'));
  for(const e of events) {const row=element('button',undefined,'event-row');const info=element('div');info.append(element('strong',(e.unitName?e.unitName+' · ':'')+e.title),element('small',e.category==='OTHER'?tr('회의·기타'):tr('사격'),e.category==='OTHER'?'event-kind category-other':'event-kind'),element('p',e.allDay?`${e.startDate} → ${e.endDate}`:`${e.start.replace('T',' ')} → ${e.end.replace('T',' ')}`,'muted'),element('small',`${e.ownerName}${e.rangeName?' · ['+e.rangeCode+'] '+e.rangeName:''}${e.category==='OTHER'&&e.location?' · '+e.location:''}`));info.append(element('small',tr(e.phaseLabel||'조율 중'),'schedule-phase phase-'+(e.phase||'COORDINATING')));row.classList.toggle('event-cancelled',!activeEvent(e));row.append(info);if(conflict(e))row.append(element('span',tr('사격 날짜 중복'),'badge'));row.onclick=()=>openEvent(e);
    const item=element('div',undefined,'event-list-item');item.append(row);
    if(!state.closed&&e.owner===state.me.id){const edit=element('button',tr('날짜 수정'),'event-date-edit');edit.type='button';edit.setAttribute('aria-label',e.title+tr(' 날짜 수정'));edit.onclick=()=>{openEvent(e);$('#event-form').elements.startDate.focus();};item.append(edit);}
    $('#event-list').append(item);
  }
  limitMonthlyEventList();list.scrollTop=scrollTop;
}
function limitMonthlyEventList(){
  const list=$('#event-list'),items=Array.from(list.children).filter(item=>item.classList.contains('event-list-item'));
  list.tabIndex=items.length>5?0:-1;
  if(items.length<=5){list.style.maxHeight='none';return;}
  if(!list.getBoundingClientRect().width)return;
  list.style.maxHeight=items.slice(0,5).reduce((height,item)=>height+item.getBoundingClientRect().height,0)+'px';
}
new ResizeObserver(limitMonthlyEventList).observe($('#event-list'));
async function refresh(){const sequence=++refreshSequence,data=await api('state');if(sequence!==refreshSequence)return;state=data;render();showPage(location.pathname,false);await Promise.all([heartbeat(),typeof refreshChat==='function'?refreshChat():Promise.resolve()]);if(location.pathname==='/chat'&&typeof openChat==='function'&&!chatPeerId)await openChat();}
function openEvent(e,key,selectedRange){
  const f=$('#event-form');f.reset();const editable=!state.closed && (!e || e.owner===state.me.id);
  for(const name of ['id','title','memo'])f.elements[name].value=e?e[name]:'';
  f.elements.location.value=e&&e.category==='OTHER'?e.location:'';f.elements.unitName.value=e?.unitName||state.settings?.unitName||'';
  $('#event-unit-options').replaceChildren();for(const unit of new Set([state.settings?.unitName,...(state.unitRoster||[]),...state.events.map(event=>event.unitName)].filter(Boolean))){const option=element('option');option.value=unit;$('#event-unit-options').append(option);}
  f.elements.startDate.value=e?(e.startDate||e.start.slice(0,10)):(key||state.settings?.date||'');f.elements.endDate.value=e?(e.endDate||e.end.slice(0,10)):(key||state.settings?.endDate||state.settings?.date||'');
  f.elements.startTime.value=e?e.start.slice(11,16):'';f.elements.endTime.value=e?e.end.slice(11,16):'';
  f.elements.category.value=e?e.category:'SHOOTING';f.elements.phase.value=e?.phase||'COORDINATING';f.elements.useTimes.checked=!!e&&e.category==='OTHER'&&!e.allDay;
  $('#event-range-options').replaceChildren();
  const chosen=e?(e.rangeId||''):(selectedRange||state.settings?.rangeId||'');
  for(const range of state.ranges){
    const card=element('label',undefined,'range-option');const input=element('input');input.type='radio';input.name='rangeId';input.value=range.id;input.checked=range.id===chosen;
    const text=element('span');text.append(element('strong',range.code),element('span',range.name));card.append(input,text);$('#event-range-options').append(card);
  }
  for(const name of ['category','phase','title','unitName','startDate','endDate','location','memo'])f.elements[name].disabled=!editable;
  updateRangeVisibility();
  $('#dialog-title').textContent=e?(editable?tr('일정 수정'):msg`${e.ownerName}님의 일정`):tr('일정 추가');
  $('#event-edit-help').textContent=state.closed?tr('일정 입력이 마감되었습니다. 관리자에게 문의해 주세요.'):e&&editable?tr('시작·종료 날짜를 변경한 뒤 일정 저장을 누르세요. 회의·기타 일정은 시간과 장소도 설정할 수 있습니다.'):e?tr('다른 관계자가 등록한 일정입니다. 날짜 조율은 작성자와 대화한 뒤 변경해 주세요.'):tr('원하는 시작·종료 날짜를 선택하세요.');
  $('#save-event').hidden=!editable;$('#delete').hidden=!e||state.closed||!(e.owner===state.me.id||state.me.admin);
  $('#overlap-hint').textContent=e&&conflict(e)?tr('사격 날짜가 겹치는 일정이 있습니다. 담당자와 협의해 주세요.'):tr('사격 날짜가 겹쳐도 등록할 수 있습니다.');
  if(typeof prepareEventFeatures==='function')prepareEventFeatures(e);
  if(typeof prepareDraft==='function')prepareDraft(e,editable);
  $('#event-dialog').showModal();
}
function updateAuthPassword() {
  const needsPassword=mode==='login'&&$('#admin-login').checked;
  $('#password-label').hidden=!needsPassword;
  $('#pin-label').hidden=needsPassword;$('#auth-form').elements.pin.disabled=needsPassword;$('#auth-form').elements.pin.required=!needsPassword;
  $('#auth-form').elements.code.required=!needsPassword;$('#code-label').hidden=needsPassword;
  $('#auth-help').textContent=needsPassword?tr('관리자는 이름과 비밀번호로 접속해 최신 초대 코드를 확인할 수 있습니다.'):mode==='join'?tr('처음 참여하는 담당자는 숫자 6자리 개인 PIN을 정해 주세요. 관리자 승인 후 입장할 수 있습니다. 이미 승인된 담당자는 기존 PIN으로 바로 입장합니다.'):tr('초대 코드·등록 이름·개인 PIN으로 로그인하세요. PIN을 잊었다면 아래 등록·재설정을 이용해 주세요.');
  $('#auth-form').elements.pin.autocomplete=mode==='join'?'new-password':'current-password';
  $('#auth-form').elements.password.required=needsPassword;$('#auth-form').elements.password.disabled=!needsPassword;$('#auth-form').elements.password.autocomplete='current-password';
}
document.querySelectorAll('[data-mode]').forEach(button=>button.onclick=()=>{
  mode=button.dataset.mode;document.querySelectorAll('[data-mode]').forEach(b=>b.classList.toggle('selected',b===button));
  $('#admin-login-option').hidden=mode!=='login';$('#admin-login').checked=false;$('#auth-form').elements.password.value='';$('#auth-form').elements.pin.value='';
  updateAuthPassword();$('#auth-status').hidden=true;$('#auth-submit').textContent=mode==='join'?tr('입장하기'):tr('들어가기');
});
$('#admin-login').onchange=updateAuthPassword;
$('#auth-form').onsubmit=run(async()=>{if(loading)return;loading=true;$('#auth-submit').disabled=true;try{const result=await api(mode==='login'&&$('#admin-login').checked?'admin-login':mode,Object.fromEntries(new FormData($('#auth-form'))));$('#auth-form').elements.password.value='';$('#auth-form').elements.pin.value='';if(result.pending){showAuth();$('#auth-status').textContent=result.alreadyPending?tr('이미 참여 신청이 접수되어 관리자 승인 대기 중입니다. 중복 신청하지 않아도 됩니다.'):tr('참여 신청을 보냈습니다. 관리자 승인 후 같은 코드와 이름으로 들어오세요.');$('#auth-status').hidden=false;}else{await refresh();if(result.rejoined)toast(tr('기존 참여 정보로 다시 입장했습니다.'));}}finally{loading=false;$('#auth-submit').disabled=false;}});
function openReport(){
  if(!state?.me.admin)return;$('#report-form').elements.month.value=dateKey(month).slice(0,7);$('#report-pdf-status').textContent='';if(state.demo)$('#report-auto-description').textContent=tr('체험 모드 · 가상 일정만 파일로 내보냅니다. 자동 보관·외부 전송은 실행하지 않습니다.');$('#report-dialog').showModal();
}
function renderAutoReport(){
  const report=state.autoPdf,reminder=state.reportReminder;$('#auto-report-banner').hidden=!state.me.admin;
  const pending=!!(state.me.admin&&reminder?.pending);
  $('#calendar-report-alert').hidden=!pending;$('#open-calendar').setAttribute('aria-label',pending?tr('일정표, 보고 알림 있음'):tr('일정표'));
  $('#open-report').classList.toggle('report-reminder-active',pending);
  $('#open-report').textContent=pending?tr('일정표 보고 · 알림'):tr('일정표 보고');
  $('#report-reminder').hidden=!pending;
  $('#report-reminder').textContent=pending?msg`${reminder.month} 일정표 보고를 다운로드해 주세요.`:'';
  if(pending){const key='report-reminder:'+state.me.id+':'+reminder.month;if(!sessionStorage.getItem(key)){sessionStorage.setItem(key,'shown');toast(reminder.month+tr(' 일정표 보고 알림입니다. 저장된 PDF를 내려받아 주세요.'));}}
  if(!report)return;
  const next=msg`다음 자동 저장: ${report.nextDate} 00:00 (한국 시간) · ${report.nextMonth} 사격 일정`;
  $('#auto-report-status').textContent=report.ready?msg`${report.month} 보고서 저장 완료 · ${formatNoticeTime(report.savedAt)}`:tr('아직 자동 저장된 보고서가 없습니다.');
  $('#auto-report-next').textContent=next;
  $('#download-saved-report').disabled=reminder?.pending?!reminder.ready:!report.ready;
  $('#report-reminder-next').textContent=reminder?tr('다음 보고 알림: ')+reminder.nextDate:'';
  $('#download-saved-report').textContent=pending?tr('이번 달 PDF 다운로드'):tr('저장된 PDF 다운로드');
  $('#report-auto-description').textContent=state.demo?tr('체험 모드 · 가상 일정만 파일로 내보냅니다. 자동 보관·외부 전송은 실행하지 않습니다.'):next+tr(' · 서버가 실행 중일 때 자동 저장되며, 중단된 기간의 누락분은 재실행 시 생성합니다.');
  $('#open-report').title=pending?msg`${reminder.month} 보고서 다운로드`:report.ready?msg`${report.month} 자동 저장 PDF 바로 다운로드`:next;
}
function downloadSavedReport(){
  if(!state?.me.admin)return;
  const reminder=state.reportReminder,target=reminder?.pending?reminder.month:state.autoPdf?.month,ready=reminder?.pending?reminder.ready:state.autoPdf?.ready;
  if(!ready){openReport();return;}
  const link=element('a');link.href='/api/report/saved?month='+encodeURIComponent(target);link.download=target+tr('_일정표_자동보고.pdf');document.body.append(link);link.click();link.remove();
  setTimeout(()=>{if(state)refresh().catch(error=>toast(error.message));},1000);
}
$('#open-report').onclick=$('#download-saved-report').onclick=downloadSavedReport;
$('#open-report-settings').onclick=$('#open-excel-report').onclick=openReport;
$('#close-report').onclick=()=>$('#report-dialog').close();
$('#download-excel').onclick=run(async()=>{
  if(!state?.me.admin)return;
  const form=$('#report-form');if(!form.reportValidity())return;
  const button=$('#download-excel'),pdfButton=$('#download-report');button.disabled=pdfButton.disabled=true;
  button.textContent=tr('엑셀 생성 중…');$('#report-pdf-status').textContent=tr('등록된 일정으로 엑셀을 만들고 있습니다.');
  try{
    const response=await fetch('/api/report/excel',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({month:form.elements.month.value,includeOther:form.elements.scope.value==='ALL'})});
    if(!response.ok){if(response.status===401)showAuth();const error=await response.json();throw new Error(serverMessage(error.error)||tr('엑셀을 생성하지 못했습니다.'));}
    const url=URL.createObjectURL(await response.blob()),link=element('a');link.href=url;link.download=form.elements.month.value+tr('_일정표.xlsx');document.body.append(link);link.click();link.remove();setTimeout(()=>URL.revokeObjectURL(url),30000);
    $('#report-pdf-status').textContent=tr('엑셀 다운로드를 시작했습니다. 브라우저 다운로드 목록에서 확인하세요.');
  }catch(error){$('#report-pdf-status').textContent=error.message;throw error;}finally{button.disabled=pdfButton.disabled=false;button.textContent=tr('엑셀 저장');}
});

$('#report-form').onsubmit=run(async()=>{
  const form=$('#report-form'),reportMonth=form.elements.month.value,button=$('#download-report');
  if(!/^\d{4}-\d{2}$/.test(reportMonth))throw new Error(tr('보고할 월을 선택해 주세요.'));
  const holidays=Object.fromEntries(Object.entries(KOREAN_HOLIDAYS[reportMonth.slice(0,4)]||{}).map(([key,value])=>[reportMonth.slice(0,4)+'-'+key,value]));
  button.disabled=true;button.textContent=tr('PDF 생성 중…');$('#report-pdf-status').textContent=tr('일정표를 만들고 있습니다.');
  try{
    const response=await fetch('/api/report/pdf',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({month:reportMonth,includeOther:form.elements.scope.value==='ALL',holidays})});
    if(!response.ok){const error=await response.json();if(response.status===401)showAuth();throw new Error(serverMessage(error.error)||tr('PDF를 저장하지 못했습니다.'));}
    const blob=await response.blob(),url=URL.createObjectURL(blob),link=element('a');link.href=url;link.download=reportMonth+tr('_일정표_보고.pdf');document.body.append(link);link.click();link.remove();setTimeout(()=>URL.revokeObjectURL(url),30000);
    $('#report-pdf-status').textContent=tr('PDF 저장을 시작했습니다. 브라우저 다운로드 목록에서 확인하세요.');toast(tr('일정표 보고 PDF를 저장했습니다.'));
  }catch(error){$('#report-pdf-status').textContent=error.message;throw error;}finally{button.disabled=false;button.textContent=tr('PDF 저장');}
});
function formatUnitRegistration(value){return new Intl.DateTimeFormat(uiLocale,{timeZone:'Asia/Seoul',year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',second:'2-digit',hour12:false}).format(new Date(value));}
let unitSearchSequence=0;
async function openUnitSearch(){
  if(!state?.me.admin)return;$('#unit-search-form').reset();$('#unit-search-filters').open=false;$('#unit-search-dialog').showModal();
  await searchUnitSchedules();
}
async function searchUnitSchedules(){
  const form=$('#unit-search-form'),payload=Object.fromEntries(new FormData(form));

  if(payload.startDate&&payload.endDate&&payload.endDate<payload.startDate)throw new Error(tr('조회 종료일은 시작일과 같거나 이후여야 합니다.'));
  const sequence=++unitSearchSequence,viewer=state.me.id,calendar=state.calendarId,button=form.querySelector('button[type="submit"]');button.disabled=true;
  $('#unit-search-summary').textContent=tr('검색 중입니다…');$('#unit-search-results').replaceChildren();$('#unit-search-members').replaceChildren();
  try{
    const result=await api('unit-search',payload);if(sequence!==unitSearchSequence||!state?.me.admin||state.me.id!==viewer||state.calendarId!==calendar)return;
    $('#unit-search-summary').textContent=result.count?msg`사격 일정 ${result.count}건 등록`:tr('등록된 사격 일정 없음');$('#unit-search-summary').classList.toggle('planned',result.count>0);
    $('#unit-search-period').textContent=payload.startDate||payload.endDate?msg`조회 기간: ${payload.startDate||tr('처음')} ~ ${payload.endDate||tr('전체')}`:tr('조회 기간: 전체 일정');
    for(const member of (payload.query.trim()?result.members:[])){const row=element('p',undefined,'unit-member-status');row.append(element('strong',member.name),element('span',member.count?msg`등록 ${member.count}건`:tr('사격 일정 미등록'),member.count?'planned-status':'unplanned-status'));$('#unit-search-members').append(row);}
    if(!result.events.length)$('#unit-search-results').append(element('p',tr('현재 검색 조건에 해당하는 사격 일정이 없습니다.'),'muted'));
    const groups=new Map();
    for(const event of result.events){const key=event.unitName?.trim()||tr('부대명 미입력 · ')+event.ownerName;if(!groups.has(key))groups.set(key,[]);groups.get(key).push(event);}
    $('#unit-search-summary').textContent=result.count?msg`등록 ${groups.size}개 부대 · 사격 일정 ${result.count}건`:tr('등록된 사격 일정이 없습니다.');
    for(const [unit,events] of groups){
      const section=element('section',undefined,'unit-schedule-group'),head=element('div',undefined,'unit-schedule-heading');head.append(element('h3',unit),element('span',events.length+tr('건'),'muted'));section.append(head);
      for(const event of events){
        const row=element('button',undefined,'unit-search-event');row.type='button';
        row.append(element('strong',event.title),element('span',msg`${event.startDate}부터 ${event.endDate}까지 ${event.phase==='CANCELLED'?tr('취소된 사격 일정'):tr('사격 예정')}`),element('small',event.ownerName+' · '+(event.rangeName||tr('사격장 미지정'))+' · '+(tr(event.phaseLabel||'조율 중')),'muted'),element('small',event.registeredAt?tr('등록: ')+formatUnitRegistration(event.registeredAt):tr('등록 시각: 기존 기록 없음'),'unit-registration-time'));
        if(event.lastChangedAt)row.append(element('small',tr('최근 변경: ')+formatUnitRegistration(event.lastChangedAt),'muted'));
        row.onclick=()=>{$('#unit-search-dialog').close();openEvent(event);};section.append(row);
      }$('#unit-search-results').append(section);
    }
  }catch(error){$('#unit-search-summary').textContent=tr('검색을 완료하지 못했습니다.');throw error;}finally{button.disabled=false;}
}
$('#open-unit-search').onclick=$('#open-unit-search-settings').onclick=run(openUnitSearch);
$('#close-unit-search').onclick=()=>$('#unit-search-dialog').close();
$('#unit-search-form').onsubmit=run(searchUnitSchedules);
$('#event-form').onsubmit=run(async()=>{
  const form=$('#event-form'), payload=Object.fromEntries(new FormData(form));
  if(payload.category==='SHOOTING'&&!payload.unitName?.trim())throw new Error(tr('부대명을 입력해 주세요.'));
  if(payload.category==='OTHER')payload.unitName='';
  if(!payload.title?.trim()||!payload.startDate||!payload.endDate)throw new Error(tr('일정의 제목과 시작·종료 날짜를 정해 주세요.'));
  if(payload.category==='SHOOTING'&&!payload.rangeId)throw new Error(tr('사격장을 선택하세요'));
  if(payload.endDate<payload.startDate)throw new Error(tr('종료 날짜는 시작 날짜와 같거나 이후여야 합니다.'));
  payload.useTimes=payload.category==='OTHER'&&form.elements.useTimes.checked;
  if(payload.useTimes){
    if(!payload.startTime||!payload.endTime)throw new Error(tr('시작·종료 시간을 입력해 주세요.'));
    if(payload.endDate+'T'+payload.endTime<=payload.startDate+'T'+payload.startTime)throw new Error(tr('종료 시간은 시작 시간 이후여야 합니다.'));
  }
  payload.requestChange=typeof draftLocked==='function'&&draftLocked();
  if(!payload.id&&typeof rememberEventSubmission==='function')payload.clientId=rememberEventSubmission(payload);
  $('#save-event').disabled=true;try{const result=await api('event',payload);if(typeof clearEventDraft==='function'){clearEventDraft();draftContext=null;}$('#event-dialog').close();await refresh();toast(result.pendingChange?tr('관리자에게 일정 변경 승인을 요청했습니다.'):tr('일정을 저장했습니다.'));}finally{$('#save-event').disabled=false;}
});
$('#delete').onclick=run(async()=>{const form=$('#event-form'),id=form.elements.id.value,event=state.events.find(item=>item.id===id);if(!event)return;const requestChange=!!event.lockedMonths?.length;const reason=form.elements.reason.value.trim();if(requestChange&&!reason)throw new Error(tr('삭제 승인 요청 사유를 입력해 주세요.'));if(!confirm(msg`${event.ownerName}님의 ‘${event.title}’ 일정을 ${requestChange?tr('삭제 승인 요청할까요?'):tr('삭제할까요? 변경 이력에서 복구할 수 있습니다.')}`))return;const result=await api('delete',{id,version:form.elements.version.value,requestChange,reason});$('#event-dialog').close();await refresh();toast(result.pendingChange?tr('삭제 승인 요청을 접수했습니다.'):tr('일정을 삭제했습니다. 변경 이력에서 복구할 수 있습니다.'));});
$('#sidebar-range-select').onchange=()=>{$('#range-quick-add').disabled=state.closed||!$('#sidebar-range-select').value;};
$('#range-quick-add').onclick=()=>{const selected=$('#sidebar-range-select').value;if(selected&&!state.closed)openEvent(null,undefined,selected);};
$('#event-form').elements.category.onchange=$('#event-form').elements.useTimes.onchange=updateRangeVisibility;
$('#add-range').onclick=()=>{if($('#range-rows').children.length>=20){toast(tr('사격장은 최대 20곳까지 등록할 수 있습니다.'));return;}const row=rangeRow();$('#range-rows').append(row);rangesDirty=true;settingsDirty=true;updateRangeEditor(row.dataset.rowKey);row.querySelector('.range-name-input').focus();};
$('#range-settings-select').onchange=()=>{settingsDirty=true;updateRangeEditor();};
$('#settings-unit').onchange=$('#settings-date').oninput=$('#settings-end-date').oninput=()=>{settingsDirty=true;validateCalendarSettings();};
$('#reset-ranges').onclick=()=>{rangesDirty=false;settingsDirty=false;$('#range-settings-select').value='';renderRanges();restoreCalendarSettings();};
$('#calendar-settings-form').onsubmit=run(async()=>{
  if(!validateCalendarSettings())return;
  const rows=Array.from($('#range-rows').children), selected=rows.find(row=>row.dataset.rowKey===$('#range-settings-select').value);
  const payload={unitName:$('#settings-unit').value,date:$('#settings-date').value,endDate:$('#settings-end-date').value,selectedRangeCode:selected.querySelector('.range-code-input').value.trim(),ranges:rows.map(row=>({id:row.dataset.id,code:row.querySelector('.range-code-input').value.trim(),name:row.querySelector('.range-name-input').value.trim()}))};
  settingsSaving=true;validateCalendarSettings();
  try{await api('calendar-settings',payload);rangesDirty=false;settingsDirty=false;await refresh();toast(tr('설정을 저장했습니다.'));}finally{settingsSaving=false;validateCalendarSettings();}
});
$('#notice-edit-form').onsubmit=run(async()=>{const button=$('#notice-edit-form button[type="submit"]');button.disabled=true;try{await api('notice/edit',noticePayload($('#notice-edit-form')));$('#notice-edit-dialog').close();await refresh();toast(tr('공지를 수정했습니다. 수정 전 내용도 이력에 보관했습니다.'));}finally{button.disabled=false;}});
$('#delete-notice').onclick=run(async()=>{
  if(!confirm(tr('이 공지를 삭제할까요? 삭제하면 공지 내용과 수정 이력이 함께 삭제됩니다.')))return;
  const form=$('#notice-edit-form'), buttons=Array.from(form.querySelectorAll('button'));
  buttons.forEach(button=>button.disabled=true);
  try{await api('notice/delete',{id:form.elements.id.value,version:form.elements.version.value});$('#notice-edit-dialog').close();nextNoticeAt=Date.now()+5000;await refresh();toast(tr('공지를 삭제했습니다.'));}
  finally{buttons.forEach(button=>button.disabled=false);}
});
$('#close-notice-edit').onclick=$('#cancel-notice-edit').onclick=()=>$('#notice-edit-dialog').close();
$('#notice-form').onsubmit=run(async()=>{const button=$('#notice-form button[type="submit"]');button.disabled=true;try{await api('notice',noticePayload($('#notice-form')));$('#notice-form').reset();activeNoticeId=null;nextNoticeAt=Date.now()+5000;await refresh();toast(tr('공지를 등록했습니다. 이전 공지는 전체 보기에서 확인할 수 있습니다.'));}finally{button.disabled=false;}});
$('#notice-next').onclick=()=>advanceNotice(1);$('#notice-prev').onclick=()=>advanceNotice(-1);
$('#notice-pause').onclick=()=>{noticePaused=!noticePaused;nextNoticeAt=Date.now()+5000;renderNotices();};
setInterval(rotateNotice,250);
$('#open-calendar').onclick=event=>{if(event.ctrlKey||event.metaKey||event.shiftKey||event.altKey)return;event.preventDefault();showPage('/');};
$('#open-notices').onclick=event=>{if(event.ctrlKey||event.metaKey||event.shiftKey||event.altKey)return;event.preventDefault();openNotices();};$('#all-notices').onclick=()=>openNotices();$('#close-notices').onclick=()=>showPage('/');
$('#write-notice').onclick=()=>{$('#notice-editor').scrollIntoView({behavior:'smooth',block:'center'});$('#notice-form').elements.notice.focus({preventScroll:true});};
$('#approval-button').onclick=run(async()=>{await refresh();if(state?.me.admin)$('#approval-dialog').showModal();});
$('#close-approvals').onclick=()=>$('#approval-dialog').close();
$('#close').onclick=$('#cancel-event').onclick=()=>$('#event-dialog').close();$('#add').onclick=()=>openEvent();
$('#prev').onclick=()=>{month.setMonth(month.getMonth()-1);render();};$('#next').onclick=()=>{month.setMonth(month.getMonth()+1);render();};
$('#today').onclick=()=>{month=new Date();month.setDate(1);render();};$('#mine').onchange=render;$('#refresh').onclick=run(refresh);
function renderInviteExpiry() {
  if(!state?.inviteCodeExpiresAt)return;
  const seconds=Math.max(0,Math.ceil((Date.parse(state.inviteCodeExpiresAt)-Date.now())/1000));
  $('#invite-expiry').textContent=msg`1시간마다 자동 변경 · 다음 변경까지 ${Math.floor(seconds/60)}분 ${String(seconds%60).padStart(2,'0')}초`;
}
setInterval(()=>{
  if(!state)return;renderInviteExpiry();
  if(Date.now()>=Date.parse(state.inviteCodeExpiresAt)&&!inviteRefreshing){inviteRefreshing=true;refresh().catch(e=>toast(e.message)).finally(()=>inviteRefreshing=false);}
},1000);
$('#invite-code').onclick=()=>$('#invite-code').select();
// 복사 API는 클릭 직후 호출해야 Safari 등의 사용자 동작 제한에 걸리지 않는다.
async function copyInviteCode(){
  if(!state)return;
  const input=$('#invite-code'),status=$('#invite-copy-status'),button=$('#copy');
  const showStatus=message=>{status.textContent=message;status.hidden=false;};
  if(!state.code){showStatus(tr('초대 코드를 불러온 뒤 다시 눌러 주세요.'));return;}
  if(!state.inviteCodeExpiresAt||Date.now()>=Date.parse(state.inviteCodeExpiresAt)){
    button.disabled=true;
    try{await refresh();if(state)showStatus(tr('초대 코드가 갱신됐습니다. 버튼을 다시 눌러 복사해 주세요.'));}
    finally{button.disabled=false;}
    return;
  }
  const code=state.code;input.value=code;button.disabled=true;
  try{
    let copied=false;
    // 네트워크 요청을 먼저 기다리지 않는다. 현재 유효한 코드만 복사한다.
    try{if(navigator.clipboard?.writeText){await navigator.clipboard.writeText(code);copied=true;}}catch{/* 아래 선택 영역 복사로 대체한다. */}
    if(!copied){
      const previous=document.activeElement;
      input.focus({preventScroll:true});input.select();input.setSelectionRange(0,code.length);
      try{copied=document.execCommand('copy');}catch{/* 수동 복사를 안내한다. */}
      if(copied&&previous?.focus)previous.focus({preventScroll:true});
    }
    if(copied){showStatus(tr('초대 코드만 복사했습니다.'));toast(tr('초대 코드만 복사했습니다.'));}
    else{showStatus(tr('자동 복사가 차단됐습니다. 선택된 코드를 길게 눌러 복사하거나 Ctrl+C(맥은 ⌘C)를 눌러 주세요.'));}
  }finally{button.disabled=false;}
}
$('#copy').onclick=run(copyInviteCode);
document.querySelector('[data-mode="login"]').click();
refresh().catch(e=>{if(state)toast(e.message);});
setInterval(heartbeat,5000);
window.addEventListener('pagehide',()=>{if(state)navigator.sendBeacon('/api/leave',new Blob([JSON.stringify({tabId})],{type:'application/json'}));});
window.addEventListener('pageshow',()=>{if(state)heartbeat();});
setInterval(()=>{if(state && !$('#event-dialog').open && !$('#notice-edit-dialog').open && !document.activeElement.closest('form'))refresh().catch(e=>toast(e.message));},30000);

$('#retry-connection').onclick=run(async()=>{if(state)await refresh();else await api('time');});
