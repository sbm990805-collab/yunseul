// 서버 시간을 기준으로 표시하고, 화면 갱신과 관계없이 매초 진행한다.
(() => {
  const clock=document.querySelector('#current-clock');
  const dateFormat=new Intl.DateTimeFormat(uiLocale,{timeZone:'Asia/Seoul',year:'numeric',month:'2-digit',day:'2-digit',weekday:'short'});
  const timeFormat=new Intl.DateTimeFormat('en-GB',{timeZone:'Asia/Seoul',hour:'2-digit',minute:'2-digit',second:'2-digit',hourCycle:'h23'});
  let anchor=Date.now(),tick=performance.now(),synced=false;
  function renderClock(){
    const now=new Date(anchor+performance.now()-tick);
    clock.dateTime=now.toISOString();clock.textContent=dateFormat.format(now)+'  '+timeFormat.format(now);
    clock.title=(synced?tr('서버 기준 현재 시간'):tr('기기 기준 현재 시간'))+tr(' · 한국 표준시 (KST)');
  }
  async function syncClock(){
    const start=performance.now();
    try{
      const response=await fetch('/api/time',{cache:'no-store'});if(!response.ok)return;
      const data=await response.json(),end=performance.now(),server=Date.parse(data.now);
      if(Number.isFinite(server)&&end-start<10000){anchor=server+(end-start)/2;tick=end;synced=true;renderClock();}
    }catch{/* 연결이 잠시 끊겨도 현재 시간은 계속 표시한다. */}
  }
  renderClock();syncClock();setInterval(renderClock,250);setInterval(syncClock,60000);
  document.addEventListener('visibilitychange',()=>{if(!document.hidden){renderClock();syncClock();}});
})();
