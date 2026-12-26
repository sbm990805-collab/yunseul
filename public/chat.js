let profilePeerId='';
let chatPeers=[], chatPeerId='', chatMessages=[], chatHasMore=false, chatPolling=false, chatThreadSequence=0, chatSending=false, chatRequest=null;
function peerName(peer){return peer.alias||peer.name;}
function resetChat(){for(const selector of ['#chat-messages','#chat-room-list','#chat-peer','#chat-personal-memo','#profile-title','#profile-meta']){const node=$(selector);if(node){node.replaceChildren();delete node.dataset.signature;}}if(typeof resetMemberRoster==='function')resetMemberRoster();chatPeers=[];chatPeerId='';chatMessages=[];chatRequest=null;chatThreadSequence++;$('#chat-message').value='';}
async function refreshChat(){
  if(!state)return;
  const owner=state.me.id,data=await api('chat');if(!state||state.me.id!==owner)return;
  chatPeers=data.peers;$('#open-chat').hidden=false;
  const admin=chatPeers.find(peer=>peer.admin);
  $('#admin-contact').hidden=state.me.admin||!admin;
  if(admin){$('#admin-contact-name').textContent=msg`${peerName(admin)} · 관리자 · ${admin.online?tr('접속 중'):tr('오프라인')}`;$('#admin-profile').dataset.peerId=admin.id;}

  const unread=chatPeers.reduce((total,peer)=>total+peer.unread,0);
  $('#chat-unread').hidden=!unread;$('#chat-unread').textContent=unread>99?'99+':'+'+unread;$('#open-chat').setAttribute('aria-label',unread?tr('대화방, 새 메시지 ')+unread+tr('개'):tr('대화방'));$('#open-chat').classList.toggle('has-unread',unread>0);
  $('#chat-connection').textContent=chatPeers.length?msg`관계자 ${chatPeers.length}명 · 새 메시지 ${unread}개`:tr('다른 관계자가 승인되면 대화를 시작할 수 있어요.');
  const select=$('#chat-peer'),signature=JSON.stringify(chatPeers.map(peer=>[peer.id,peerName(peer),peer.online,peer.away,peer.unread]));
  if(select.dataset.signature!==signature){
    select.replaceChildren(new Option(tr('대화 상대를 선택하세요'),''));
    for(const peer of chatPeers)select.add(new Option(`${peerName(peer)} · ${peer.away?tr('휴가 · 연락 제외'):peer.online?tr('접속 중'):tr('오프라인')}${peer.unread?tr(' · 새 메시지 ')+peer.unread:''}`,peer.id));
    select.value=chatPeerId;select.dataset.signature=signature;
  }
  renderChatInbox();renderChatPeer();renderPresence(state.onlineMembers||[]);if($('#members-dialog').open)renderMemberRoster();
}
function renderChatInbox(){
  const list=$('#chat-room-list'),rooms=chatPeers.filter(peer=>peer.lastAt).sort((a,b)=>(b.unread>0)-(a.unread>0)||b.lastAt.localeCompare(a.lastAt));
  const signature=JSON.stringify(rooms.map(peer=>[peer.id,peerName(peer),peer.unread,peer.lastAt,peer.lastMessage,peer.id===chatPeerId]));
  if(list.dataset.signature===signature)return;
  const scrollTop=list.scrollTop;list.replaceChildren();
  if(!rooms.length)list.append(element('p',tr('아직 받은 대화가 없습니다. 아래에서 상대를 골라 새 대화를 시작하세요.'),'muted inbox-empty'));
  for(const peer of rooms){
    const button=element('button',undefined,'chat-room-item'+(peer.id===chatPeerId?' selected':''));button.type='button';
    button.setAttribute('aria-label',peerName(peer)+tr('님과 대화')+(peer.unread?tr(', 새 메시지 ')+peer.unread+tr('개'):''));button.setAttribute('aria-pressed',String(peer.id===chatPeerId));
    const head=element('span',undefined,'chat-room-head');head.append(element('strong',peerName(peer)));
    if(peer.unread)head.append(element('span','+'+peer.unread,'chat-room-unread'));
    button.append(head,element('span',peer.lastMessage,'chat-room-preview'));button.onclick=run(()=>selectChatPeer(peer.id));list.append(button);
  }
  list.dataset.signature=signature;list.scrollTop=scrollTop;
}
function renderChatPeer(){
  const peer=chatPeers.find(p=>p.id===chatPeerId);
  $('#edit-chat-contact').disabled=!peer;
  $('#chat-message').disabled=!peer||peer.away||chatSending;$('#chat-send').disabled=!peer||peer.away||chatSending||!$('#chat-message').value.trim();
  $('#chat-peer-status').textContent=peer?`${peerName(peer)} · ${peer.away?tr('휴가 · 연락 제외 중 — 다른 관리자를 선택해 주세요.'):peer.online?tr('● 현재 접속 중'):tr('오프라인 · 메시지를 남길 수 있어요.')}`:tr('접속자 프로필에서 ‘대화하기’를 선택해 시작할 수도 있습니다.');
  $('#chat-personal-memo').textContent=peer?.memo?tr('나만의 메모: ')+peer.memo:'';$('#chat-personal-memo').hidden=!peer?.memo;
}
async function openChat(peerId=''){
  showPage('/chat');await refreshChat();
  const unreadPeer=chatPeers.filter(peer=>peer.unread>0).sort((a,b)=>b.lastAt.localeCompare(a.lastAt))[0];
  const recentPeer=chatPeers.filter(peer=>peer.lastAt).sort((a,b)=>b.lastAt.localeCompare(a.lastAt))[0];
  const chosen=peerId||unreadPeer?.id||chatPeerId||recentPeer?.id||'';
  if(chosen!==chatPeerId||!chatMessages.length)await selectChatPeer(chosen);else await loadChatThread();
}
async function selectChatPeer(peerId){
  if(chatSending)return;
  chatPeerId=peerId;chatThreadSequence++;chatMessages=[];chatHasMore=false;chatRequest=null;
  $('#chat-peer').value=peerId;$('#chat-message').value='';$('#chat-error').hidden=true;
  renderChatInbox();renderChatPeer();renderChatMessages(true);
  if(peerId){await loadChatThread();$('#chat-message').focus({preventScroll:true});}
}
function renderChatMessages(forceBottom=false,prepend=false){
  const panel=$('#chat-messages'),atBottom=panel.scrollHeight-panel.scrollTop-panel.clientHeight<70;
  const signature=JSON.stringify(chatMessages.map(message=>[message.id,message.read]));
  if(panel.dataset.signature!==signature||!chatMessages.length){
    const oldHeight=panel.scrollHeight,oldTop=panel.scrollTop;panel.replaceChildren();
    if(!chatMessages.length)panel.append(element('p',chatPeerId?tr('아직 대화가 없습니다. 첫 메시지를 보내 보세요.'):tr('대화할 관계자를 선택해 주세요.'),'chat-empty'));
    for(const message of chatMessages){
      const own=message.senderId===state.me.id,row=element('div',undefined,'chat-message-row'+(own?' own':''));
      const bubble=element('div',message.body,'chat-bubble');
      const timestamp=element('time',formatNoticeTime(message.createdAt),'chat-time');timestamp.dateTime=message.createdAt;
      row.append(bubble,timestamp);panel.append(row);
    }
    panel.dataset.signature=signature;
    if(forceBottom||atBottom)panel.scrollTop=panel.scrollHeight;
    else panel.scrollTop=oldTop+(prepend?Math.max(0,panel.scrollHeight-oldHeight):0);
  }
  $('#chat-older').hidden=!chatHasMore;
}
async function loadChatThread(older=false){
  if(!state||!chatPeerId)return;
  const peerId=chatPeerId,sequence=++chatThreadSequence,owner=state.me.id;
  const payload={peerId,markRead:$('#chat-dialog').open&&document.visibilityState==='visible'};
  if(older&&chatMessages.length)payload.before=chatMessages[0].id;
  const data=await api('chat/thread',payload);
  if(!state||state.me.id!==owner||chatPeerId!==peerId||sequence!==chatThreadSequence)return;
  const merged=new Map(chatMessages.map(message=>[message.id,message]));for(const message of data.messages)merged.set(message.id,message);
  const firstLoad=!chatMessages.length;chatMessages=Array.from(merged.values()).sort((a,b)=>a.createdAt.localeCompare(b.createdAt));
  if(older||firstLoad)chatHasMore=data.hasMore;
  renderChatMessages(firstLoad,older);if(payload.markRead){await refreshChat();}
}
function openContact(peerId){
  const peer=chatPeers.find(p=>p.id===peerId);if(!peer)return;
  const form=$('#contact-form');form.elements.peerId.value=peer.id;form.elements.alias.value=peer.alias;form.elements.memo.value=peer.memo;
  $('#contact-original').textContent=tr('실제 이름: ')+peer.name;$('#contact-dialog').showModal();
}
async function openProfile(peerId){
  await refreshChat();const peer=chatPeers.find(p=>p.id===peerId);if(!peer)return;
  profilePeerId=peer.id;$('#profile-title').textContent=peerName(peer);
  $('#profile-meta').textContent=`${peer.admin?tr('관리자'):tr('참여자')} · ${peer.online?tr('접속 중'):tr('오프라인')}`;
  $('#profile-dialog').showModal();
}
$('#admin-profile').onclick=run(()=>openProfile($('#admin-profile').dataset.peerId));
$('#close-profile').onclick=()=>$('#profile-dialog').close();
$('#profile-chat').onclick=run(async()=>{$('#profile-dialog').close();await openChat(profilePeerId);});
$('#profile-settings').onclick=()=>{$('#profile-dialog').close();openContact(profilePeerId);};
$('#open-chat').onclick=event=>{if(event.ctrlKey||event.metaKey||event.shiftKey||event.altKey)return;run(()=>openChat())(event);};
$('#close-chat').onclick=()=>showPage('/');
$('#chat-peer').onchange=run(event=>selectChatPeer(event.target.value));
$('#chat-older').onclick=run(async()=>{const button=$('#chat-older');button.disabled=true;try{await loadChatThread(true);}finally{button.disabled=false;}});
$('#edit-chat-contact').onclick=()=>openContact(chatPeerId);
$('#close-contact').onclick=$('#cancel-contact').onclick=()=>$('#contact-dialog').close();
$('#contact-form').onsubmit=run(async()=>{
  const button=$('#contact-form button[type="submit"]');button.disabled=true;
  try{await api('contact',Object.fromEntries(new FormData($('#contact-form'))));$('#contact-dialog').close();await refresh();toast(tr('내 화면의 이름 표시와 개인 메모를 적용했습니다.'));}finally{button.disabled=false;}
});
$('#chat-message').oninput=renderChatPeer;
$('#chat-message').onkeydown=event=>{if(event.key==='Enter'&&!event.shiftKey&&!event.isComposing&&event.keyCode!==229){event.preventDefault();$('#chat-form').requestSubmit();}};
$('#chat-form').onsubmit=async event=>{
  event.preventDefault();if(!state||!chatPeerId||chatSending)return;
  const message=$('#chat-message').value.trim();if(!message)return;
  const peerId=chatPeerId;
  if(!chatRequest||chatRequest.peerId!==peerId||chatRequest.message!==message)chatRequest={peerId,message,clientId:crypto.randomUUID()};
  chatSending=true;$('#chat-peer').disabled=true;$('#chat-error').hidden=true;renderChatPeer();
  try{await api('chat/send',chatRequest);$('#chat-message').value='';chatRequest=null;await loadChatThread();$('#chat-messages').scrollTop=$('#chat-messages').scrollHeight;await refreshChat();}
  catch(error){$('#chat-error').textContent=error.message+($('#chat-message').value?tr(' 입력한 내용은 남겨 두었습니다.'):tr(' 메시지는 전송됐지만 대화 갱신을 완료하지 못했습니다.'));$('#chat-error').hidden=false;}
  finally{chatSending=false;$('#chat-peer').disabled=false;renderChatPeer();$('#chat-message').focus({preventScroll:true});}
};
setInterval(async()=>{
  if(!state||chatPolling)return;chatPolling=true;
  try{await refreshChat();if($('#chat-dialog').open&&!$('#contact-dialog').open)await loadChatThread();}
  catch(error){if(state)$('#chat-connection').textContent=tr('대화 연결을 다시 확인하고 있어요.');}
  finally{chatPolling=false;}
},3000);

if(state)refreshChat().catch(()=>{});

// The chat directory already includes every approved member, including offline users.
let memberRosterSignature='',memberSearchValue='';
function resetMemberRoster(){memberRosterSignature='';memberSearchValue='';$('#member-roster').replaceChildren();$('#member-search').value='';$('#member-results-count').textContent='';}
function participantRoster(){
  if(!state)return [];const units=new Map();for(const event of state.events||[])if(event.unitName){if(!units.has(event.owner))units.set(event.owner,new Set());units.get(event.owner).add(event.unitName);}
  return [{id:state.me.id,name:state.me.name,alias:'',admin:state.me.admin,online:true},...chatPeers].map(peer=>({...peer,units:[...(units.get(peer.id)||[])]})).sort((a,b)=>(b.id===state.me.id)-(a.id===state.me.id)||Number(b.admin)-Number(a.admin)||peerName(a).localeCompare(peerName(b),'ko'));
}
function filterParticipants(roster,query){const term=query.normalize('NFKC').toLocaleLowerCase('ko').replace(/\s+/g,'');return roster.filter(peer=>[peer.name,peer.alias,...peer.units].some(value=>(value||'').normalize('NFKC').toLocaleLowerCase('ko').replace(/\s+/g,'').includes(term)));}
function renderMemberRoster(){
  if(!state)return;const list=$('#member-roster'),roster=participantRoster(),query=$('#member-search').value,filtered=filterParticipants(roster,query),signature=JSON.stringify([state.calendarId,state.me.id,query,filtered.map(peer=>[peer.id,peer.name,peer.alias,peer.admin,peer.online,peer.away,peer.units])]);
  $('#member-results-count').textContent=query.trim()?msg`전체 ${roster.length}명 중 ${filtered.length}명 검색됨`:msg`전체 ${roster.length}명 · 접속 중 ${roster.filter(peer=>peer.online).length}명`;
  if(signature===memberRosterSignature)return;memberRosterSignature=signature;const scroll=query===memberSearchValue?list.scrollTop:0;memberSearchValue=query;list.replaceChildren();
  for(const peer of filtered){
    const item=element('li',undefined,'member-roster-item'),content=element(peer.id===state.me.id?'div':'button',undefined,'member-roster-person');if(content.tagName==='BUTTON'){content.type='button';content.setAttribute('aria-label',peerName(peer)+tr('님 프로필 보기'));content.onclick=run(async()=>{$('#members-dialog').close();await openProfile(peer.id);});}
    const avatar=element('span',Array.from(peerName(peer))[0]||'?','member-roster-avatar');avatar.setAttribute('aria-hidden','true');const info=element('span',undefined,'member-roster-info');info.append(element('strong',peerName(peer)+(peer.id===state.me.id?tr(' · 나'):'')),element('small',(peer.admin?tr('관리자'):tr('참여자'))+(peer.units.length?' · '+peer.units.join(', '):''),'muted'));
    const status=element('span',peer.away?tr('휴가 · 연락 제외'):peer.online?tr('접속 중'):tr('오프라인'),'member-roster-status'+(peer.online?' is-online':''));content.append(avatar,info,status);item.append(content);list.append(item);
  }
  if(!filtered.length)list.append(element('li',tr('검색 결과가 없습니다. 이름이나 부대명을 다시 입력해 주세요.'),'member-roster-empty'));
  limitMemberRoster();list.scrollTop=scroll;
}
function limitMemberRoster(){const list=$('#member-roster'),rows=Array.from(list.children).filter(row=>row.classList.contains('member-roster-item'));list.style.setProperty('--member-list-limit',rows.length>10?Math.ceil(rows.slice(0,10).reduce((height,row)=>height+row.getBoundingClientRect().height,0))+'px':'10000px');$('#member-scroll-hint').hidden=list.scrollHeight<=list.clientHeight+1;}
$('#summary').onclick=run(async()=>{if(!state)return;resetMemberRoster();$('#members-dialog').showModal();$('#member-results-count').textContent=tr('참여자를 확인하고 있습니다…');await refreshChat();if(state&&$('#members-dialog').open){renderMemberRoster();$('#member-search').focus();}});
$('#member-search').oninput=renderMemberRoster;$('#close-members').onclick=()=>$('#members-dialog').close();window.addEventListener('resize',()=>{if($('#members-dialog').open)limitMemberRoster();});
