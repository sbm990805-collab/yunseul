const fs = require('node:fs')
const vm = require('node:vm')
const assert = require('node:assert/strict')
const source = fs.readFileSync('public/i18n.js','utf8')
function language(browser, saved, search = '') {
  const picker = {addEventListener(){}}
  const context = vm.createContext({
    URLSearchParams, location:{search}, navigator:{language:browser},
    localStorage:{getItem(){ if (saved instanceof Error) throw saved; return saved }},
    document:{documentElement:{}, querySelector(){return picker},querySelectorAll(){return []},
      addEventListener(){},createTreeWalker(){return {nextNode:()=>false}}},
    NodeFilter:{SHOW_TEXT:4}
  })
  vm.runInContext(source,context)
  return context
}
const ja = language('ja-JP',null)
assert.equal(ja.document.documentElement.lang,'ja')
assert.equal(language('ja','ko').tr('일정 저장'),'일정 저장')
assert.equal(language('ko-KR','ja').tr('일정 저장'),'予定を保存')
assert.equal(language('ja-JP',new Error()).tr('참여자로 체험'),'参加者として試す')
assert.equal(language('en',null).document.documentElement.lang,'ko')
assert.equal(language('ko','ko','?lang=ja').document.documentElement.lang,'ja')
assert.equal(ja.serverMessage('중복된 부대명입니다: 일정 추가'),'部隊名が重複しています。 일정 추가')
assert.equal(ja.notificationTitle('일정 등록: 일정 삭제'),'予定の登録：일정 삭제')
assert.equal(ja.msg(['','님의 일정'],'일정 삭제 {0}'),'일정 삭제 {0}さんの予定')
assert.equal(ja.tr('constructor'),'constructor')
const messages=vm.runInContext('japaneseMessages',ja)
const variables = text => (text.match(/\{\d+\}/g)||[]).sort()
for(const [key,value] of Object.entries(messages)){
  assert.ok(value.trim() && !/[가-힣]/.test(value),key)
  assert.deepEqual(variables(key),variables(value),key)
}
console.log('PASS',Object.keys(messages).length,'messages, locale precedence, placeholders and input preservation')
