const vm=require('node:vm'),fs=require('node:fs'),assert=require('node:assert/strict');
function deferred(){let resolve,reject;const promise=new Promise((a,b)=>{resolve=a;reject=b;});return {promise,resolve,reject};}
function fixture(){
 const nodes=new Map(),listeners={},timers=[];
 function node(){return {tagName:'DIV',hidden:true,disabled:false,textContent:'private',value:'private',dataset:{},attrs:{},children:[],resetCount:0,replaceChildren(...children){this.children=children;this.textContent='';},reset(){this.resetCount++;this.value='';},setAttribute(k,v){this.attrs[k]=v;},removeAttribute(k){delete this.attrs[k];},querySelectorAll(){return this.submits||[];}};}
 const $=key=>{if(!nodes.has(key))nodes.set(key,node());return nodes.get(key);};
 const context=vm.createContext({$,sessionEpoch:0,refreshSequence:0,state:{me:{id:'user'}},pendingActions:new WeakSet(),AbortController,TypeError,Error,console,activeNoticeId:'private',noticePaused:false,rangesDirty:false,settingsDirty:false,chatPeers:[],chatPeerId:'',chatMessages:[],chatRequest:null,chatThreadSequence:0,document:{body:{dataset:{}},querySelectorAll(){return [];}},window:{addEventListener(name,fn){listeners[name]=fn;}},setTimeout(fn){timers.push(fn);return timers.length;},clearTimeout(){},toast(){},element(){return node();},fetch:async()=>({ok:true,json:async()=>({ok:true})})});
 const app=fs.readFileSync('public/app.js','utf8');vm.runInContext(app.slice(app.indexOf('function setConnectionState('),app.indexOf('\nfunction element(')),context);
 const chat=fs.readFileSync('public/chat.js','utf8');vm.runInContext(chat.slice(chat.indexOf('function resetChat(){'),chat.indexOf('\nasync function refreshChat')),context);
 return {context,$,timers};
}
(async()=>{
 const f=fixture(),gate=deferred(),button={disabled:false},form={tagName:'FORM',submits:[button],attrs:{},querySelectorAll(){return this.submits;},setAttribute(k,v){this.attrs[k]=v;},removeAttribute(k){delete this.attrs[k];}};
 let calls=0;f.context.operation=async()=>{calls++;await gate.promise;};f.context.event={currentTarget:form,preventDefault(){}};
 const first=vm.runInContext('run(operation)(event)',f.context),second=vm.runInContext('run(operation)(event)',f.context);await second;assert.equal(calls,1);assert.equal(button.disabled,true);gate.resolve();await first;assert.equal(button.disabled,false);assert.equal(form.attrs['aria-busy'],undefined);
 f.$('#event-form').value='작성 중인 내용';f.context.fetch=async()=>{throw new TypeError('network disconnected');};await assert.rejects(vm.runInContext("api('event',{title:'초안'})",f.context),/입력 내용은 그대로/);assert.equal(f.$('#event-form').value,'작성 중인 내용');assert.equal(f.$('#connection-status').hidden,false);
 const timed=fixture();timed.context.fetch=(_url,options)=>new Promise((_resolve,reject)=>options.signal.addEventListener('abort',()=>{const error=new Error('timeout');error.name='AbortError';reject(error);}));const pending=vm.runInContext("api('event',{title:'초안'})",timed.context);timed.timers[0]();await assert.rejects(pending,/저장 결과/);
 const stale=fixture(),body=deferred();stale.context.fetch=async()=>({ok:true,json:()=>body.promise});const response=vm.runInContext("api('state')",stale.context);await Promise.resolve();vm.runInContext('sessionEpoch++',stale.context);body.resolve({private:'previous user data'});await assert.rejects(response,error=>error.stale===true);
 const privacy=fixture();for(const key of ['#chat-messages','#chat-room-list','#recent-notices','#event-list','#notice-history','#unit-search-results'])privacy.$(key).children=['private'];vm.runInContext('showAuth()',privacy.context);for(const key of ['#chat-messages','#chat-room-list','#recent-notices','#event-list','#notice-history','#unit-search-results'])assert.equal(privacy.$(key).children.length,0);assert.equal(privacy.$('#invite-code').value,'');assert.equal(privacy.$('#issued-pin-code').value,'');assert.equal(privacy.$('#pin-code-result').hidden,true);assert.equal(privacy.context.state,null);
 console.log('PASS: duplicate submit guard, network/timeout input preservation, stale responses after logout rejected, private DOM cleared');
})().catch(error=>{console.error(error);process.exitCode=1;});
