// 날짜를 직접 입력하거나 기존 브라우저 달력에서 선택할 수 있는 공통 입력란.
(() => {
  function normalizedDate(value){
    const text=value.trim();let parts;
    if(/^\d{8}$/.test(text))parts=[text.slice(0,4),text.slice(4,6),text.slice(6,8)];
    else{const match=text.match(/^(\d{4})\s*[-./]\s*(\d{1,2})\s*[-./]\s*(\d{1,2})\s*\.?$/);if(!match)return null;parts=match.slice(1);}
    const [year,month,day]=parts.map(Number),days=[31,year%4===0&&(year%100!==0||year%400===0)?29:28,31,30,31,30,31,31,30,31,30,31];
    if(year<1||month<1||month>12||day<1||day>days[month-1])return null;
    return `${parts[0]}-${String(month).padStart(2,'0')}-${String(day).padStart(2,'0')}`;
  }
  function enhanceDateInput(input){
    if(input.classList.contains('typed-date'))return;
    const label=(input.labels?.[0]?.textContent||tr('날짜')).trim();
    const wrapper=document.createElement('span');wrapper.className='date-entry';
    input.before(wrapper);wrapper.append(input);input.type='text';input.inputMode='numeric';input.placeholder='YYYY-MM-DD';input.maxLength=14;input.autocomplete='off';input.spellcheck=false;input.pattern='[0-9]{4}-[0-9]{2}-[0-9]{2}';
    input.classList.add('typed-date');if(!input.hasAttribute('aria-label'))input.setAttribute('aria-label',label);
    const button=document.createElement('button');button.type='button';button.className='date-picker-button';button.title=tr('달력에서 선택');button.setAttribute('aria-label',label+tr(' 달력에서 선택'));
    button.innerHTML='<svg viewBox="0 0 24 24" width="19" height="19" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><rect x="3" y="5" width="18" height="16" rx="2"/><path d="M7 2v6M17 2v6M3 11h18"/></svg>';
    const picker=document.createElement('input');picker.type='date';picker.className='native-date-picker';picker.tabIndex=-1;picker.setAttribute('aria-hidden','true');
    // 달력 보조 입력은 제출 대상에서 제외한다. 원래 input만 같은 이름으로 제출한다.
    wrapper.append(button,picker);
    function validate(){
      const value=input.value,canonical=normalizedDate(value);
      let error='';
      if(value&&(!canonical||canonical!==value))error=tr('실제 날짜를 YYYY-MM-DD 형식으로 입력해 주세요. 예: 2026-10-30');
      if(!error&&value&&input.min&&value<input.min)error=input.min+tr(' 또는 이후 날짜를 입력해 주세요.');
      if(!error&&value&&input.max&&value>input.max)error=input.max+tr(' 또는 이전 날짜를 입력해 주세요.');
      input.setCustomValidity(error);button.disabled=input.disabled||input.readOnly;
      picker.disabled=button.disabled;picker.min=input.min;picker.max=input.max;
      input.setAttribute('aria-invalid',String(!!error));
    }
    function normalize(){const before=input.value,value=normalizedDate(before);if(value)input.value=value;validate();if(input.value!==before)input.dispatchEvent(new Event('input',{bubbles:true}));}
    input.addEventListener('input',validate);input.addEventListener('change',normalize);input.addEventListener('blur',normalize);
    // 캘린더 설정/일정 수정에서 코드가 값을 채워도 검증 상태가 남지 않게 한다.
    for(const property of ['value','min','max']){
      const descriptor=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,property);
      Object.defineProperty(input,property,{configurable:true,get(){return descriptor.get.call(this);},set(value){descriptor.set.call(this,value);validate();}});
    }
    new MutationObserver(validate).observe(input,{attributes:true,attributeFilter:['min','max','disabled','readonly']});
    button.addEventListener('click',()=>{
      normalize();picker.value=normalizedDate(input.value)||'';picker.min=input.min;picker.max=input.max;
      if(typeof picker.showPicker==='function'){try{picker.showPicker();return;}catch{/* 네이티브 입력을 직접 누를 수 있게 표시한다. */}}
      picker.classList.add('native-date-picker-visible');picker.removeAttribute('aria-hidden');picker.tabIndex=0;picker.focus();
    });
    picker.addEventListener('change',()=>{
      input.value=picker.value;picker.classList.remove('native-date-picker-visible');picker.setAttribute('aria-hidden','true');picker.tabIndex=-1;
      input.dispatchEvent(new Event('input',{bubbles:true}));input.dispatchEvent(new Event('change',{bubbles:true}));input.focus({preventScroll:true});
    });
    input.form?.addEventListener('reset',()=>setTimeout(validate,0));validate();
  }
  window.enhanceDateInput=enhanceDateInput;
  for(const input of document.querySelectorAll('input[type="date"]'))enhanceDateInput(input);
})();
