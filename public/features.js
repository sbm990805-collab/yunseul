let managementTool='units',historyEventId='',historyCursor='',historyBusy=false,historySequence=0;
const changeLabels={CREATE:tr('일정 등록'),UPDATE:tr('일정 수정'),DELETE:tr('일정 삭제'),RESTORE:tr('일정 복구'),REQUEST_CREATE:tr('등록 승인 요청'),REQUEST_UPDATE:tr('수정 승인 요청'),REQUEST_DELETE:tr('삭제 승인 요청'),REQUEST_RESTORE:tr('복구 승인 요청'),REQUEST_APPROVED:tr('변경 요청 승인'),REQUEST_REJECTED:tr('변경 요청 거절'),REPORT_CONFIRMED:tr('보고 완료·일정 확정'),REPORT_REOPENED:tr('일정 확정 해제'),ROSTER_UPDATED:tr('참여 부대 변경'),PIN_CODE_ISSUED:tr('일회용 설정 PIN 발급'),PIN_ENROLLED:tr('PIN 등록'),PIN_CHANGED:tr('PIN 변경'),BACKUP_CREATED:tr('수동 백업'),BACKUP_RESTORED:tr('백업 복원'),BASELINE:tr('기존 일정 기록')};
Object.assign(changeLabels,{HANDOVER:tr('담당자 인계'),HANDOVER_REQUESTED:tr('담당자 인계 요청'),HANDOVER_WAITING_ADMIN:tr('후임 수락'),HANDOVER_APPROVED:tr('담당자 인계 승인'),HANDOVER_REJECTED:tr('담당자 인계 거절'),HANDOVER_CANCELLED:tr('담당자 인계 취소'),UNIT_SUBMITTED:tr('부대 작성 완료'),UNIT_REOPENED:tr('부대 작성 완료 해제')});
const reportLabels={CONFIRMED:tr('보고 완료·확정'),CHANGED:tr('재보고 필요'),REOPENED:tr('확정 해제')};
const requestLabels={PENDING:tr('승인 대기'),APPROVED:tr('승인'),REJECTED:tr('거절'),CANCELLED:tr('취소')};
function toolButton(label,fn,className=''){
  const button=element('button',label,className);button.type='button';button.onclick=run(async()=>{button.disabled=true;try{await fn();}finally{button.disabled=false;}});return button;
}
function eventDescription(event){
  if(!event||!event.id)return tr('없음');
  return msg`${event.unitName?event.unitName+' · ':''}${event.title}\n${event.startDate} ~ ${event.endDate}${event.rangeName?' · '+event.rangeName:''}\n작성자: ${event.ownerName}`;
}
function renderFeatures(){
  if(typeof renderOperations==='function')renderOperations();
  $('#my-change-requests').hidden=state.me.admin;$('#open-management').hidden=!state.me.admin;$('#open-management').textContent=state.changeRequestCount?msg`관리 도구 · 승인 ${state.changeRequestCount}`:tr('관리 도구');
  if(!state.me.admin){const button=toolButton(tr('내 PIN'),()=>{$('#pin-change-form').reset();$('#pin-change-dialog').showModal();});$('#account').insertBefore(button,$('#account').lastChild);}
  const select=$('#settings-unit'),current=select.value;
  for(const unit of [state.settings?.unitName,...(state.unitRoster||[])].filter(Boolean))if(!Array.from(select.options).some(option=>option.value===unit))select.add(new Option(unit,unit));select.value=settingsDirty?current:(state.settings?.unitName||current);
  if($('#management-dialog').open)renderConfirmedReports();
}
function draftLocked(){
  if(!state)return false;const form=$('#event-form'),old=state.events.find(event=>event.id===form.elements.id.value);
  if(old?.lockedMonths?.length)return true;
  const start=form.elements.startDate.value.slice(0,7),end=form.elements.endDate.value.slice(0,7);
  return !!(start&&end&&(state.confirmedReports||[]).some(report=>['CONFIRMED','CHANGED'].includes(report.status)&&(report.includeOther||form.elements.category.value==='SHOOTING')&&report.month>=start&&report.month<=end));
}
function prepareEventFeatures(event){
  const form=$('#event-form');form.elements.version.value=event?.version||'';$('#event-history').hidden=!event;
  $('#event-history').onclick=()=>{$('#event-dialog').close();openScheduleHistory(event.id).catch(error=>toast(error.message));};updateEventApprovalUI();
}
function historyValue(item,key){
  if(key==='phaseLabel')return tr(item.phaseLabel||'없음')
  if(key==='category')return item.category==='SHOOTING'?tr('사격 일정'):tr('회의·기타 일정')
  return item[key]||tr('없음')
}
function updateEventApprovalUI(){
  if(!state)return;const locked=draftLocked(),form=$('#event-form');
  $('#event-request-label').hidden=!locked;form.elements.reason.disabled=!locked||state.closed;form.elements.reason.required=locked&&!state.closed;
  $('#event-lock-help').hidden=!locked;$('#event-lock-help').textContent=tr('보고가 확정된 월입니다. 변경 사유를 작성하면 관리자 승인 요청으로 접수됩니다.');
  $('#save-event').textContent=locked?tr('일정 변경 승인 요청'):tr('일정 저장');$('#delete').textContent=locked?tr('삭제 승인 요청'):tr('일정 삭제');
}
for(const field of ['category','startDate','endDate'])$('#event-form').elements[field].addEventListener('change',updateEventApprovalUI);
async function openScheduleHistory(eventId=''){
  if(!state)return;historySequence++;historyBusy=false;historyEventId=eventId;historyCursor='';$('#schedule-history').replaceChildren();$('#history-dialog').showModal();await loadHistory();
}
async function loadHistory(){
  if(historyBusy)return;const sequence=historySequence;historyBusy=true;$('#history-more').disabled=true;
  try{
    const data=await api('event/history',{eventId:historyEventId,before:historyCursor});if(sequence!==historySequence)return;
    if(!data.items.length&&!historyCursor)$('#schedule-history').append(element('p',tr('아직 기록된 변경 이력이 없습니다.'),'muted'));
    for(const change of data.items){
      const card=element('article',undefined,'history-card');const head=element('div',undefined,'tool-row-head');head.append(element('strong',changeLabels[change.action]||tr('일정 기록')),element('span',change.actor+' · '+formatNoticeTime(change.at),'muted'));card.append(head);
      const before=change.before,after=change.after,subject=after.id?after:before;
      if(subject.id)card.append(element('p',eventDescription(subject),'history-description'));
      if(before.id&&after.id){const details=element('details');details.append(element('summary',tr('변경 전·후 비교')));const fields=[['title',tr('일정 이름')],['unitName',tr('부대')],['startDate',tr('시작 날짜')],['endDate',tr('종료 날짜')],['start',tr('시작 시각')],['end',tr('종료 시각')],['rangeName',tr('사격장')],['location',tr('장소')],['memo',tr('메모')],['category',tr('종류')],['phaseLabel',tr('일정 상태')]];for(const [key,label] of fields)if(before[key]!==after[key])details.append(element('p',`${label}: ${historyValue(before,key)} → ${historyValue(after,key)}`,'history-diff'));card.append(details);}
      if(change.reason&&!['REQUEST_APPROVED','REQUEST_REJECTED','BACKUP_CREATED','BACKUP_RESTORED','PIN_CODE_ISSUED'].includes(change.action))card.append(element('p',change.reason,'muted'));
      if(change.canRestore)card.append(toolButton(before.lockedMonths?.length?tr('복구 승인 요청'):tr('삭제한 일정 복구'),async()=>{
        const locked=!!before.lockedMonths?.length;let reason='';if(locked){reason=prompt(tr('복구 승인을 요청할 사유를 입력해 주세요.'));if(!reason?.trim())return;}else if(!confirm(msg`‘${before.title}’ 일정을 복구할까요?`))return;
        const result=await api('event/restore',{historyId:change.id,requestChange:locked,reason});await refresh();toast(result.pendingChange?tr('복구 승인 요청을 접수했습니다.'):tr('일정을 복구했습니다.'));$('#schedule-history').replaceChildren();historyCursor='';await loadHistory();
      }));$('#schedule-history').append(card);
    }
    historyCursor=data.cursor;$('#history-more').hidden=!data.hasMore;
  }finally{if(sequence===historySequence){historyBusy=false;$('#history-more').disabled=false;}}
}
async function openManagement(tool='units'){
  if(!state?.me.admin)return;$('#management-status').textContent='';$('#unit-status-month').value=dateKey(month).slice(0,7);$('#confirm-report-form').elements.month.value=dateKey(month).slice(0,7);$('#confirm-report-form').elements.reported.checked=false;$('#unit-roster').value=(state.unitRoster||[]).join('\n');$('#pin-code-result').hidden=true;$('#operating-settings-form').elements.calendarName.value=state.calendarName;$('#operating-settings-form').elements.deadline.value=state.deadline||'';$('#management-dialog').showModal();await selectManagementTool(tool);
}
async function selectManagementTool(tool){
  managementTool=tool;document.querySelectorAll('[data-tool]').forEach(button=>{button.classList.toggle('selected',button.dataset.tool===tool);button.setAttribute('aria-pressed',String(button.dataset.tool===tool));});document.querySelectorAll('[data-tool-panel]').forEach(panel=>panel.hidden=panel.dataset.toolPanel!==tool);
  $('#management-status').textContent='';
  if(tool==='units')await loadUnitStatus();if(tool==='reports')renderConfirmedReports();if(tool==='requests')await loadRequests();if(tool==='security')renderMemberPins();if(tool==='backups')await loadBackups();
}
async function loadUnitStatus(){
  const value=$('#unit-status-month').value;if(!value)return;const result=await api('units/status',{month:value});$('#unit-status-list').replaceChildren();
  $('#unit-status-summary').textContent=result.total?msg`${result.total}개 부대 · 일정 등록 ${result.complete} · 작성 완료 ${result.submitted||0} · 미등록 ${result.missing}`:tr('참여 부대 목록을 먼저 설정해 주세요.');
  if(result.unmapped)$('#unit-status-list').append(element('p',msg`참여 부대 목록과 연결되지 않은 사격 일정 ${result.unmapped}건이 있습니다. 기존 일정의 부대명을 입력하거나 목록을 확인해 주세요.`,'muted'));
  for(const unit of result.units){const row=element('article',undefined,'tool-list-row');const head=element('div',undefined,'tool-row-head');head.append(element('strong',unit.unit),element('span',(unit.submitted?tr('작성 완료 · '):unit.count?tr('작성 중 · '):'')+(unit.count?msg`등록 ${unit.count}건`:unit.submitted&&unit.noSchedule?tr('사격 없음'):tr('미등록')),unit.submitted?'status-success':'status-warning'));row.append(head);for(const event of unit.events)row.append(element('p',`${event.startDate} ~ ${event.endDate} · ${event.title} · ${event.ownerName}`,'muted'));$('#unit-status-list').append(row);}
}
function renderConfirmedReports(){
  const list=$('#confirmed-report-list');list.replaceChildren();if(!state.confirmedReports?.length)list.append(element('p',tr('아직 보고 완료로 등록한 월이 없습니다.'),'muted'));
  for(const report of state.confirmedReports||[]){const card=element('article',undefined,'tool-list-row');const head=element('div',undefined,'tool-row-head');head.append(element('strong',report.month+' · '+(reportLabels[report.status]||report.status)),element('span',report.includeOther?tr('전체 일정'):tr('사격 일정'),'muted'));card.append(head,element('p',report.actor+' · '+formatNoticeTime(report.at),'muted'));
    const actions=element('div',undefined,'tool-actions');const link=element('a',tr('확정 시점 PDF'),'button');link.href='/api/report/final?month='+encodeURIComponent(report.month);link.download=report.month+tr('_확정보고.pdf');actions.append(link);
    if(['CONFIRMED','CHANGED'].includes(report.status))actions.append(toolButton(tr('확정 해제'),async()=>{const reason=prompt(report.month+tr(' 확정을 해제하는 사유를 입력해 주세요.'));if(!reason?.trim())return;await api('report/reopen',{month:report.month,reason});await refresh();renderConfirmedReports();toast(tr('확정을 해제했습니다.'));}));
    card.append(actions);list.append(card);
  }
}
async function loadRequests(target='#change-request-list'){
  const data=await api('change-requests'),list=$(target);list.replaceChildren();if(!data.items.length)list.append(element('p',tr('접수된 변경 요청이 없습니다.'),'muted'));
  for(const request of data.items){const card=element('article',undefined,'history-card');const head=element('div',undefined,'tool-row-head');head.append(element('strong',(changeLabels[request.action]||tr('일정 변경'))+' · '+requestLabels[request.status]),element('span',request.requester+' · '+formatNoticeTime(request.at),'muted'));card.append(head);
    const comparison=element('div',undefined,'request-comparison');for(const [label,event] of [[tr('변경 전'),request.before],[tr('변경 후'),request.after]]){const block=element('div');block.append(element('small',label,'muted'),element('p',eventDescription(event),'history-description'));comparison.append(block);}card.append(comparison,element('p',tr('요청 사유: ')+request.reason,'history-description'));
    if(request.status==='PENDING'&&state.me.admin){const actions=element('div',undefined,'tool-actions');for(const [action,label] of [['approve',tr('승인')],['reject',tr('거절')]])actions.append(toolButton(label,async()=>{if(!confirm(label===tr('승인')?tr('이 변경을 승인해 반영할까요? 해당 월은 재보고 필요로 표시됩니다.'):tr('이 요청을 거절할까요?')))return;await api('change-requests/decide',{id:request.id,action});await refresh();await loadRequests();toast(tr('변경 요청을 ')+label+tr('했습니다.'));},action==='approve'?'primary':''));card.append(actions);}list.append(card);
  }
}
function renderMemberPins(){
  const list=$('#member-pin-list');list.replaceChildren();const members=[...(state.managedMembers||[]),...(state.pendingMembers||[])];if(!members.length)list.append(element('p',tr('아직 참여자가 없습니다.'),'muted'));
  for(const member of members){const row=element('article',undefined,'tool-list-row');const head=element('div',undefined,'tool-row-head');const info=element('div');info.append(element('strong',member.name),element('p',(member.accountName&&member.accountName!==member.name?tr('로그인 이름: ')+member.accountName+' · ':'')+(member.pinSet?tr('PIN 등록됨'):tr('PIN 등록 필요')),'muted'));head.append(info,toolButton(tr('일회용 PIN 발급'),async()=>{
      if(!confirm(msg`${member.name}님에게 30분간 유효한 숫자 6자리 일회용 설정 PIN을 발급할까요? 기존에 발급한 일회용 PIN은 만료됩니다.`))return;
      const result=await api('pin/enrollment',{id:member.id});$('#issued-pin-code').value=result.code;$('#pin-code-expiry').textContent=member.name+tr(' · 만료 ')+formatNoticeTime(result.expiresAt);$('#pin-code-result').hidden=false;$('#pin-code-result').scrollIntoView({behavior:'smooth',block:'nearest'});
    }));row.append(head);list.append(row);}
}
async function loadBackups(){
  const data=await api('backups'),list=$('#backup-list');list.replaceChildren();if(!data.items.length)list.append(element('p',tr('첫 자동 백업을 준비하고 있습니다. 지금 백업도 사용할 수 있습니다.'),'muted'));
  for(const backup of data.items){const row=element('article',undefined,'tool-list-row'),head=element('div',undefined,'tool-row-head');const label=({daily:tr('자동 백업'),manual:tr('수동 백업'),'before-restore':tr('복원 직전 백업')})[backup.kind];head.append(element('strong',label+' · '+formatNoticeTime(backup.at)),toolButton(tr('복원'),()=>{const form=$('#backup-restore-form');form.reset();form.elements.id.value=backup.id;$('#restore-backup-summary').textContent=label+' · '+formatNoticeTime(backup.at);$('#backup-restore-dialog').showModal();}));row.append(head,element('p',Math.max(1,Math.round(backup.bytes/1024))+' KB','muted'));list.append(row);}
}
$('#open-management').onclick=run(()=>openManagement());$('#close-management').onclick=()=>$('#management-dialog').close();
for(const button of document.querySelectorAll('[data-tool]'))button.onclick=run(()=>selectManagementTool(button.dataset.tool));
$('#refresh-unit-status').onclick=run(loadUnitStatus);
$('#roster-form').onsubmit=run(async()=>{const units=$('#unit-roster').value.split('\n').map(unit=>unit.trim()).filter(Boolean);await api('units',{units});await refresh();await loadUnitStatus();toast(tr('참여 부대 목록을 저장했습니다.'));});
$('#confirm-report-form').onsubmit=run(async()=>{const form=$('#confirm-report-form'),button=form.querySelector('button[type=submit]');if(!form.elements.reported.checked)return;if(!confirm(form.elements.month.value+tr(' 일정을 보고 완료로 등록하고 확정할까요?')))return;button.disabled=true;try{await api('report/confirm',{month:form.elements.month.value,includeOther:form.elements.scope.value==='ALL',reported:true});form.elements.reported.checked=false;await refresh();renderConfirmedReports();toast(tr('보고 완료로 등록하고 일정을 확정했습니다.'));}finally{button.disabled=false;}});
$('#copy-pin-code').onclick=run(async()=>{await navigator.clipboard.writeText($('#issued-pin-code').value);toast(tr('일회용 설정 PIN만 복사했습니다.'));});
$('#create-backup').onclick=run(async()=>{const button=$('#create-backup');button.disabled=true;try{await api('backups/create',{});await loadBackups();toast(tr('현재 상태를 백업했습니다.'));}finally{button.disabled=false;}});
$('#close-backup-restore').onclick=()=>{$('#backup-restore-form').reset();$('#backup-restore-dialog').close();};
$('#backup-restore-form').onsubmit=run(async()=>{const form=$('#backup-restore-form'),button=form.querySelector('button[type=submit]');button.disabled=true;try{const payload=Object.fromEntries(new FormData(form));if(payload.confirmation===tr('복원'))payload.confirmation='복원';await api('backups/restore',payload);form.reset();$('#backup-restore-dialog').close();await refresh();await loadBackups();toast(tr('백업을 복원했습니다. 복원 직전 상태도 보관되어 있습니다.'));}finally{button.disabled=false;}});
$('#open-history').onclick=run(()=>openScheduleHistory());$('#close-history').onclick=()=>$('#history-dialog').close();$('#history-more').onclick=run(loadHistory);
// HTML과 스크립트의 갱신 시점이 달라도 PIN 길이 제한을 같은 값으로 맞춘다.
function configureEnrollmentPin(){
  const input=$('#pin-enroll-form').elements.enrollmentCode;
  input.minLength=6;input.maxLength=6;input.pattern='[0-9]{6}';input.inputMode='numeric';input.placeholder=tr('숫자 6자리');input.autocomplete='one-time-code';input.setCustomValidity('');
}
configureEnrollmentPin();
$('#open-pin-enroll').onclick=()=>{configureEnrollmentPin();const form=$('#pin-enroll-form');form.reset();form.elements.code.value=$('#auth-form').elements.code.value;form.elements.name.value=$('#auth-form').elements.name.value;$('#pin-enroll-status').textContent='';$('#pin-enroll-dialog').showModal();};
$('#open-pin-enroll-management').onclick=$('#open-pin-enroll').onclick;
$('#close-pin-enroll').onclick=()=>{$('#pin-enroll-form').reset();$('#pin-enroll-dialog').close();};
$('#pin-enroll-form').onsubmit=run(async()=>{const form=$('#pin-enroll-form');if(form.elements.pin.value!==form.elements.pinConfirm.value)throw new Error(tr('PIN 확인이 일치하지 않습니다.'));const button=form.querySelector('button[type=submit]');button.disabled=true;try{await api('pin/enroll',Object.fromEntries(new FormData(form)));form.reset();$('#pin-enroll-dialog').close();toast(tr('PIN을 등록했습니다. 초대 코드·이름·PIN으로 입장해 주세요.'));}finally{button.disabled=false;}});
$('#close-pin-change').onclick=()=>{$('#pin-change-form').reset();$('#pin-change-dialog').close();};
$('#pin-change-form').onsubmit=run(async()=>{const form=$('#pin-change-form');if(form.elements.pin.value!==form.elements.pinConfirm.value)throw new Error(tr('PIN 확인이 일치하지 않습니다.'));const button=form.querySelector('button[type=submit]');button.disabled=true;try{await api('pin/change',Object.fromEntries(new FormData(form)));form.reset();$('#pin-change-dialog').close();toast(tr('개인 PIN을 변경했습니다.'));}finally{button.disabled=false;}});
if(state)renderFeatures();

$('#operating-settings-form').onsubmit=run(async()=>{await api('settings',Object.fromEntries(new FormData($('#operating-settings-form'))));await refresh();toast(tr('캘린더 이름과 마감 설정을 저장했습니다.'));});

$('#my-change-requests').onclick=run(async()=>{$('#my-requests-dialog').showModal();await loadRequests('#my-request-list');});$('#close-my-requests').onclick=()=>$('#my-requests-dialog').close();
