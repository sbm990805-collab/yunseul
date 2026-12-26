let currentOperation='conflicts',operationSequence=0,conflictRows=[],conflictCursor='',conflictTotal=0,alertCursor='',alertAnchor='',operationsPolling=false;
const phaseNames={COORDINATING:tr('조율 중'),CONFIRMED:tr('확정'),CANCELLED:tr('취소')};
const handoverNames={WAITING_TARGET:tr('후임 수락 대기'),WAITING_ADMIN:tr('관리자 승인 대기'),APPROVED:tr('인계 완료'),REJECTED:tr('거절'),CANCELLED:tr('취소')};
function resetOperations(){
  operationSequence++;conflictRows=[];conflictCursor='';conflictTotal=0;alertCursor='';alertAnchor='';
  for(const selector of ['#conflict-items','#notification-items','#completion-items','#handover-items'])$(selector).replaceChildren();
  $('#handover-form').reset();$('#handover-form').elements.source.replaceChildren();$('#handover-form').elements.target.replaceChildren();$('#handover-form').elements.unit.replaceChildren();$('#alert-count').hidden=true;$('#handover-count').hidden=true;
}
function renderOperations(summary=state?.operations){
  $('#open-alerts').hidden=!state;if(!state)return;
  if(summary)state.operations=summary;
  const unread=Number(state.operations?.unread||0),pending=Number(state.operations?.handoverPending||0);
  $('#alert-count').hidden=!unread;$('#alert-count').textContent=unread>99?'99+':String(unread);$('#open-alerts').setAttribute('aria-label',tr('변경 알림함')+(unread?tr(', 읽지 않은 알림 ')+unread+tr('개'):''));
  $('#handover-count').hidden=!pending;$('#handover-count').textContent=String(pending);
  const selected=dateKey(month).slice(0,7),from=selected+'-01',last=dateKey(new Date(month.getFullYear(),month.getMonth()+1,0));
  const events=state.events.filter(e=>e.start.slice(0,10)<=last&&(e.endDate||e.end.slice(0,10))>=from);let count=0;
  for(let i=0;i<events.length&&count<100;i++)for(let j=i+1;j<events.length;j++)if(shootingConflict(events[i],events[j])){count++;if(count>=100)break;}
  $('#conflict-count').textContent=count>=100?'99+':String(count);$('#open-conflicts').classList.toggle('has-conflicts',count>0);
}
async function openOperations(operation){
  if(!state)return;$('#operations-month').value=dateKey(month).slice(0,7);$('#operations-status').textContent='';
  if(!$('#operations-dialog').open)$('#operations-dialog').showModal();await selectOperation(operation);
}
async function selectOperation(operation){
  currentOperation=operation;document.querySelectorAll('[data-operation]').forEach(button=>{button.classList.toggle('selected',button.dataset.operation===operation);button.setAttribute('aria-pressed',String(button.dataset.operation===operation));});
  document.querySelectorAll('[data-operation-panel]').forEach(panel=>panel.hidden=panel.dataset.operationPanel!==operation);$('#operations-period').hidden=['alerts','handovers'].includes(operation);await reloadOperation();
}
async function reloadOperation(){
  const sequence=++operationSequence,operation=currentOperation;$('#operations-status').textContent=tr('불러오는 중…');
  try{if(operation==='alerts')await loadNotifications(false,sequence);if(operation==='conflicts')await loadConflicts(sequence);if(operation==='units')await loadCompletions(sequence);if(operation==='handovers')await loadHandovers(sequence);}catch(error){if(sequence===operationSequence)$('#operations-status').textContent=error.message;throw error;}
}
function operationMonth(){const value=$('#operations-month').value;if(!/^\d{4}-\d{2}$/.test(value))throw new Error(tr('조회할 월을 선택해 주세요.'));return value;}
async function coordinationChat(peerId){document.querySelectorAll('dialog[open]').forEach(dialog=>dialog.close());await openChat(peerId);}
function eventCard(event,chat=true){
  const card=element('article',undefined,'comparison-event');card.append(element('strong',(event.unitName||tr('부대 미입력'))+' · '+event.title),element('p',event.startDate+' ~ '+event.endDate),element('p',(event.rangeCode?'['+event.rangeCode+'] ':'')+(event.rangeName||tr('사격장 미지정'))),element('p',event.ownerName+' · '+(phaseNames[event.phase]||tr('조율 중')),'muted'));
  const actions=element('div',undefined,'tool-actions');actions.append(toolButton(tr('일정 보기'),()=>{$('#operations-dialog').close();openEvent(state.events.find(e=>e.id===event.id)||event);}));if(chat&&event.owner!==state.me.id)actions.append(toolButton(tr('담당자와 대화'),()=>coordinationChat(event.owner)));card.append(actions);return card;
}
async function loadConflicts(sequence,append=false){
  const units=$('#conflict-unit'),range=$('#conflict-range'),oldUnit=units.value,oldRange=range.value;
  if(!append){units.replaceChildren(new Option(tr('전체 부대'),''));range.replaceChildren(new Option(tr('전체 사격장'),''));
    for(const unit of new Set(state.events.filter(e=>e.category==='SHOOTING'&&activeEvent(e)).map(e=>e.unitName).filter(Boolean)))units.add(new Option(unit,unit));for(const r of state.ranges)range.add(new Option(r.code+' · '+r.name,r.id));units.value=oldUnit;range.value=oldRange;if(!units.value)units.value='';if(!range.value)range.value='';}
  $('#conflicts-more').disabled=true;
  try{const data=await api('conflicts',{month:operationMonth(),unit:units.value,range:range.value,cursor:append?conflictCursor:''});if(!state||sequence!==operationSequence||currentOperation!=='conflicts')return;
    conflictRows=append?[...conflictRows,...data.items]:data.items;conflictCursor=data.cursor;conflictTotal=data.total;$('#conflicts-more').hidden=!data.hasMore;renderConflicts();
  }finally{if(sequence===operationSequence)$('#conflicts-more').disabled=false;}
}
function renderConflicts(){
  const rows=conflictRows,list=$('#conflict-items');list.replaceChildren();$('#operations-status').textContent=operationMonth()+tr(' · 중복 일정 ')+conflictTotal+tr('쌍')+(conflictTotal>rows.length?' · '+rows.length+tr('쌍 표시'):'');
  if(!rows.length)list.append(element('p',tr('선택한 조건에 겹치는 사격 일정이 없습니다.'),'empty-operation'));
  for(const pair of rows){const item=element('article',undefined,'conflict-pair');item.append(element('h3',pair.startDate+(pair.endDate===pair.startDate?'':' ~ '+pair.endDate)),element('p',pair.sameRange?tr('같은 사격장 · 날짜 중복'):tr('서로 다른 사격장 · 날짜 중복'),pair.sameRange?'conflict-kind':'muted'));const comparison=element('div',undefined,'event-comparison');comparison.append(eventCard(pair.first),eventCard(pair.second));item.append(comparison);list.append(item);}
}
async function loadNotifications(append=false,sequence=operationSequence){
  const data=await api('notifications',{before:append?alertCursor:''});if(!state||sequence!==operationSequence||currentOperation!=='alerts')return;const list=$('#notification-items');if(!append){list.replaceChildren();alertAnchor=data.anchor;}
  alertCursor=data.cursor;renderOperations(data.summary);$('#notifications-more').hidden=!data.hasMore;$('#alerts-read-all').disabled=!data.summary.unread;$('#operations-status').textContent=tr('읽지 않은 알림 ')+data.summary.unread+tr('개');
  if(!data.items.length&&!append)list.append(element('p',tr('아직 받은 변경 알림이 없습니다.'),'empty-operation'));
  for(const item of data.items){const card=element('article',undefined,'notification-row'+(!item.read?' unread':''));card.dataset.id=item.id;const head=element('div',undefined,'tool-row-head');head.append(element('strong',notificationTitle(item.title)),element('span',item.read?tr('읽음'):tr('새 알림'),item.read?'muted':'status-warning'));card.append(head,element('p',item.actor+' · '+formatNoticeTime(item.at),'muted'));
    const actions=element('div',undefined,'tool-actions');if(!item.read)actions.append(toolButton(tr('읽음'),async()=>{renderOperations(await api('notifications/read',{ids:[item.id]}));await loadNotifications();}));
    if(item.eventId){const event=state.events.find(e=>e.id===item.eventId);if(event)actions.append(toolButton(tr('일정 보기'),async()=>{renderOperations(await api('notifications/read',{ids:[item.id]}));$('#operations-dialog').close();openEvent(event);}));else actions.append(toolButton(tr('삭제된 일정 이력 보기'),async()=>{renderOperations(await api('notifications/read',{ids:[item.id]}));$('#operations-dialog').close();await openScheduleHistory(item.eventId);}));}
    if(item.kind.startsWith('HANDOVER_'))actions.append(toolButton(tr('인계 확인'),async()=>{renderOperations(await api('notifications/read',{ids:[item.id]}));const target=item.title.match(/^\d{4}-\d{2}/)?.[0];if(target)$('#handover-form').elements.month.value=target;await selectOperation('handovers');}));if(item.kind.startsWith('REQUEST_')||item.kind==='CHANGE_REQUEST')actions.append(toolButton(tr('승인 요청 확인'),async()=>{renderOperations(await api('notifications/read',{ids:[item.id]}));$('#operations-dialog').close();return state.me.admin?openManagement('requests'):$('#my-change-requests').click();}));if(item.kind.startsWith('UNIT_')||item.kind==='SUBMISSION_INVALIDATED')actions.append(toolButton(tr('작성 완료 확인'),async()=>{renderOperations(await api('notifications/read',{ids:[item.id]}));const target=item.title.match(/^\d{4}-\d{2}/)?.[0];if(target)$('#operations-month').value=target;await selectOperation('units');}));card.append(actions);list.append(card);
  }
}
async function loadCompletions(sequence){
  const data=await api('unit-completions',{month:operationMonth()});if(!state||sequence!==operationSequence||currentOperation!=='units')return;const list=$('#completion-items');list.replaceChildren();$('#operations-status').textContent=data.total?data.month+' · '+data.total+tr('개 부대 중 ')+data.submitted+tr('개 작성 완료'):tr('관리 도구 → 부대 작성 현황에서 참여 부대 목록을 먼저 설정해 주세요.');
  if(!data.total&&state.me.admin)list.append(toolButton(tr('참여 부대 목록 설정'),()=>{$('#operations-dialog').close();return openManagement('units');}));
  if(data.unmapped)list.append(element('p',tr('부대 목록에 연결되지 않은 사격 일정 ')+data.unmapped+tr('건이 있습니다. 일정의 부대명을 확인해 주세요.'),'status-warning'));
  for(const unit of data.units){const row=element('article',undefined,'tool-list-row');const head=element('div',undefined,'tool-row-head');head.append(element('strong',unit.unit),element('span',unit.submitted?tr('작성 완료'):unit.count?tr('작성 중'):tr('일정 미등록'),unit.submitted?'status-success':'status-warning'));row.append(head,element('p',tr('진행 사격 일정 ')+unit.count+tr('건')+(unit.cancelled?tr(' · 취소 ')+unit.cancelled+tr('건'):''),'muted'));
    for(const event of unit.events)row.append(element('p',event.startDate+' ~ '+event.endDate+' · '+event.title+' · '+event.ownerName,'completion-event'));
    if(unit.submitted)row.append(element('p',(unit.noSchedule?tr('사격 없음 · '):'')+unit.submittedBy+' · '+formatNoticeTime(unit.submittedAt),'muted'));
    if(unit.canSubmit){const button=toolButton(unit.submitted?tr('작성 완료 해제'):unit.count?tr('작성 완료'):tr('사격 없음으로 작성 완료'),async()=>{
      const noSchedule=!unit.count;if(!confirm(unit.unit+tr('의 ')+data.month+tr(' 작성을 ')+(unit.submitted?tr('완료 해제할까요?'):noSchedule?tr('사격 없음으로 완료할까요?'):tr('완료로 표시할까요?'))))return;
      await api('unit-completions/set',{month:data.month,unit:unit.unit,fingerprint:unit.fingerprint,done:!unit.submitted,noSchedule});await refresh();await loadCompletions(operationSequence);toast(tr('작성 완료 상태를 반영했습니다.'));},unit.submitted?'':'primary');row.append(button);}else row.append(element('p',tr('해당 부대 일정 담당자 또는 관리자만 완료 처리할 수 있습니다.'),'muted'));list.append(row);
  }
}
function handoverPreview(){
  const form=$('#handover-form'),selected=form.elements.month.value,source=form.elements.source.value,unit=form.elements.unit.value;
  if(!selected||!source||!unit){$('#handover-preview').textContent=tr('인계할 월·부대·현재 담당자를 선택해 주세요. 부대가 없다면 먼저 일정에 부대명을 입력해 주세요.');form.querySelector('button[type="submit"]').disabled=true;return;}
  const events=state.events.filter(e=>e.owner===source&&(e.unitName||'').replace(/\s+/g,'').toLowerCase()===unit.replace(/\s+/g,'').toLowerCase()&&e.startDate.slice(0,7)<=selected&&e.endDate.slice(0,7)>=selected);
  $('#handover-preview').textContent=events.length?selected+' · '+unit+tr(' · 인계 대상 ')+events.length+tr('건')+(events.some(e=>e.lockedMonths?.length)?tr(' · 보고 확정된 월은 인계 승인 후 재보고 필요로 바뀝니다.'):''):tr('선택한 조건에 인계할 일정이 없습니다. 부대명이 비어 있는 일정은 먼저 부대명을 입력해 주세요.');
  for(const option of form.elements.target.options)option.disabled=option.dataset.ready==='false'||option.value===source;
  form.querySelector('button[type="submit"]').disabled=!events.length||!form.elements.target.value||form.elements.target.selectedOptions[0]?.disabled;
}
async function loadHandovers(sequence){
  const data=await api('handovers');if(!state||sequence!==operationSequence||currentOperation!=='handovers')return;const form=$('#handover-form'),source=form.elements.source.value,target=form.elements.target.value,unit=form.elements.unit.value;
  if(!form.elements.month.value)form.elements.month.value=$('#operations-month').value;
  form.elements.source.replaceChildren();form.elements.target.replaceChildren(new Option(tr('후임 담당자를 선택하세요'),''));
  for(const member of data.members){if(state.me.admin||member.id===state.me.id)form.elements.source.add(new Option(member.name,member.id));const option=new Option(member.name+(member.ready?'':tr(' · PIN 등록 필요')),member.id);option.dataset.ready=String(member.ready);form.elements.target.add(option);}
  form.elements.source.value=Array.from(form.elements.source.options).some(o=>o.value===source)?source:state.me.id;form.elements.target.value=target;
  form.elements.unit.replaceChildren(new Option(tr('부대를 선택하세요'),''));for(const name of new Set([...(state.unitRoster||[]),...state.events.map(e=>e.unitName)].filter(Boolean)))form.elements.unit.add(new Option(name,name));form.elements.unit.value=unit;handoverPreview();
  const list=$('#handover-items');list.replaceChildren();$('#operations-status').textContent=tr('인계 요청 ')+data.items.length+tr('건');if(!data.items.length)list.append(element('p',tr('아직 담당자 인계 요청이 없습니다.'),'empty-operation'));
  for(const h of data.items){const row=element('article',undefined,'tool-list-row');const head=element('div',undefined,'tool-row-head');head.append(element('strong',h.month+' · '+h.unit),element('span',handoverNames[h.status],h.status==='APPROVED'?'status-success':'status-warning'));row.append(head,element('p',h.source+' → '+h.target+' · '+h.count+tr('건')),element('p',h.reason,'history-description'),element('p',formatNoticeTime(h.at),'muted'));
    const actions=element('div',undefined,'tool-actions');for(const [allowed,action,label] of [[h.canAccept,'accept',tr('인계 수락')],[h.canApprove,'approve',tr('최종 승인')],[h.canReject,'reject',tr('거절')],[h.canCancel,'cancel',tr('요청 취소')]])if(allowed)actions.append(toolButton(label,async()=>{if(!confirm(label===tr('최종 승인')?tr('후임 담당자에게 일정 수정 권한을 인계할까요? 확정 보고는 재보고 필요로 바뀔 수 있습니다.'):label+tr('할까요?')))return;await api('handovers/decide',{id:h.id,action});await refresh();await loadHandovers(operationSequence);toast(tr('인계 요청을 처리했습니다.'));},action==='approve'||action==='accept'?'primary':''));row.append(actions);list.append(row);
  }
}
$('#open-alerts').onclick=run(()=>openOperations('alerts'));$('#open-conflicts').onclick=run(()=>openOperations('conflicts'));$('#open-unit-completions').onclick=run(()=>openOperations('units'));$('#open-handovers').onclick=run(()=>openOperations('handovers'));
$('#close-operations').onclick=()=>{$('#operations-dialog').close();operationSequence++;};for(const button of document.querySelectorAll('[data-operation]'))button.onclick=run(()=>selectOperation(button.dataset.operation));
$('#reload-operations').onclick=run(reloadOperation);$('#operations-month').onchange=run(reloadOperation);$('#conflict-unit').onchange=$('#conflict-range').onchange=run(reloadOperation);$('#conflicts-more').onclick=run(()=>loadConflicts(operationSequence,true));
$('#alerts-refresh').onclick=run(reloadOperation);$('#notifications-more').onclick=run(()=>loadNotifications(true));$('#alerts-read-all').onclick=run(async()=>{if(!alertAnchor)return;renderOperations(await api('notifications/read',{anchor:alertAnchor}));await loadNotifications();});
$('#handover-form').oninput=$('#handover-form').onchange=handoverPreview;$('#handover-form').onsubmit=run(async()=>{const form=$('#handover-form');if(!form.reportValidity())return;const payload=Object.fromEntries(new FormData(form));if(!confirm(payload.month+' '+payload.unit+tr(' 담당자 인계를 요청할까요? 후임 수락과 관리자 승인이 필요합니다.')))return;await api('handovers/create',payload);form.elements.reason.value='';await refresh();await loadHandovers(operationSequence);toast(tr('후임 담당자에게 인계 수락을 요청했습니다.'));});
setInterval(async()=>{if(!state||operationsPolling)return;operationsPolling=true;const member=state.me.id;try{const data=await api('operations/summary');if(state?.me.id===member)renderOperations(data);}catch{/* 일시적인 통신 오류는 다음 갱신 때 재시도한다. */}finally{operationsPolling=false;}},10000);
if(state)renderOperations();
