// The Alarms page of the phone app in a browser, with a stand-in for the phone. From Rise 1.4.
// node android/webtest/alarms.cjs [folder for pictures]
const assert=require('node:assert/strict'),path=require('node:path'),os=require('node:os'),fs=require('node:fs')
const {chromium}=require(process.env.PLAYWRIGHT||'playwright')
const page=path.join(__dirname,'../app/src/main/assets/alarms'),shots=process.argv[2]||fs.mkdtempSync(path.join(os.tmpdir(),'alarms-'))
;(async()=>{
const browser=await chromium.launch(process.env.CHANNEL?{channel:process.env.CHANNEL}:{})
try{
const p=await browser.newPage({viewport:{width:360,height:740}})
const errors=[]
p.on('pageerror',e=>errors.push(e))
await p.route("https://alarms.test/**",r=>r.fulfill({path:path.join(page,new URL(r.request().url()).pathname.split('/').pop())}))
await p.addInitScript(()=>{
window.state=localStorage.state||'null';window.allowed=[false,false,false,true]
window.Native={leave:()=>window.left=true,timerFullscreen:x=>window.full=x,pictureInPicture:()=>window.pip=true,sample:i=>window.sample=i,document:b=>window.exporting=b,theme:t=>window.mode=t,read:()=>state,write:(old,s)=>{if(state!==old)return false;localStorage.state=state=s;return true},access:()=>JSON.stringify(allowed),request:i=>allowed[i]=true,display:r=>window.ringing=r}
})
await p.goto('https://alarms.test/index.html')
await p.waitForSelector('#permissions')
await p.evaluate(()=>{for(let i=0;i<3;i++){document.querySelectorAll('#permissions button')[i].click();tick()}})
assert.equal(await p.locator('#permissions button:disabled').count(),4)
await p.click('dialog .wide')
assert.equal(await p.evaluate(()=>mode),'dark')
await p.screenshot({path:shots+'/first.png'})
await p.click('#back')
assert.equal(await p.evaluate(()=>window.left),true)
await p.evaluate(()=>edit(-1))
await p.screenshot({path:shots+'/edit.png'})
await p.click('dialog [aria-label=Close]')
assert.equal(await p.evaluate(()=>dlg.open),false)
await p.evaluate(()=>{
 settings()
 document.querySelector('[data-mode=dark]').click()
})
assert.equal(await p.evaluate(()=>mode),'dark')
await p.screenshot({path:shots+'/dark.png'})
await p.evaluate(()=>{
 document.querySelector('[data-mode=oled]').click()
 const choose=(id,value)=>{let el=document.getElementById(id);el.value=value;el.dispatchEvent(new Event('change'))}
 choose('fade',30);choose('vibration',2);choose('newLevel',2);choose('newTone',2)
 choose('newNap',10);choose('weekStart',1);choose('limit',1)
 $('#repeatDefaults button').click()
 $('.multi .chips button').click()
 $('#military').click()
})
await p.reload()
await p.waitForSelector('#permissions')
await p.evaluate(()=>{allowed.fill(true);dlg.close();tick()})
assert.equal(await p.evaluate(()=>getComputedStyle(document.body).backgroundColor),'rgb(0, 0, 0)')
await p.screenshot({path:shots+'/oled.png'})
assert.deepEqual(await p.evaluate(()=>{edit(-1);return [draft.repeat,draft.tone,draft.level,draft.snooze,draft.chain,alarms[0].tone,alarms[0].snooze,data.fade,data.vibration,data.military]}),['1',2,2,10,[0],0,5,30,2,true])
await p.evaluate(()=>{dlg.close();settings();resetOptions();$('dialog .primary').click();leaveSettings()})
assert.equal(await p.evaluate(()=>mode),'dark')
console.log('Themes, saved defaults, existing alarms and reset passed')
// Simulate the viewport left after the native container reserves the system bars.
for(const [width,height,top,bottom] of [[448,998,48,24],[448,998,48,48]]){
 await p.setViewportSize({width,height:height-top-bottom})
 for(const selector of ['header','#back','#tools button:last-child']){
  const box=await p.locator(selector).boundingBox()
  assert(box.y+top>=top && box.x>=0 && box.x+box.width<=width)
 }
 await p.click('#tools button:last-child')
 assert.equal(await p.locator('.settingsTitle h2').textContent(),'Settings')
 await p.click('.settingsTitle button:last-child')
 for(const i of [1,2,3,0]){
  const tab=p.locator('nav button').nth(i)
  await tab.evaluate(el=>el.click())
  assert.equal(await tab.getAttribute('class'),'active')
  const box=await tab.boundingBox()
  assert(box.y+box.height+top<=height-bottom)
  assert(box.x>=0 && box.x+box.width<=width)
 }
}
console.log('All four tabs passed at Pixel XL simulated gesture and button viewports')
await p.evaluate(()=>{
 draw(1)
 document.querySelectorAll('.fields input')[1].value=10
 runClock()
})
const endTime=await p.evaluate(()=>data.timer.end)
await p.click('[aria-label="Full screen"]')
assert.equal(await p.evaluate(()=>window.full),true)
await p.screenshot({path:shots+'/timer-full.png'})
await p.click('#floatingTimer [aria-label="Pop-up"]')
const grip=await p.locator('#dragTimer').boundingBox()
await p.mouse.move(grip.x+20,grip.y+20)
await p.mouse.down()
await p.mouse.move(42,210,{steps:4})
await p.mouse.up()
const moved=await p.locator('#dragTimer').boundingBox()
assert(moved.y<220 && moved.y>160)
assert.equal(await p.evaluate(()=>data.timer.end),endTime)
await p.evaluate(()=>draw(0))
await p.click('#floatingTimer [aria-label="Pause timer"]')
assert.equal(await p.evaluate(()=>data.timer.end),undefined)
await p.screenshot({path:shots+'/timer-popup.png'})
await p.click('#floatingTimer [aria-label="Resume timer"]')
await p.click('#floatingTimer [aria-label="Full screen"]')
await p.setViewportSize({width:920,height:400})
assert(await p.evaluate(()=>overlay.scrollHeight<=overlay.clientHeight))
await p.click('#floatingTimer [aria-label="Over apps"]')
assert.equal(await p.evaluate(()=>window.pip),true)
await p.evaluate(()=>returnFromPip())
assert.equal(await p.evaluate(()=>viewMode),'full')
await p.evaluate(()=>{timerBack();draw(1);timerMode('mini')})
await p.setViewportSize({width:360,height:740})
await p.waitForTimeout(150)
assert(await p.evaluate(()=>overlay.getBoundingClientRect().bottom<$('nav').getBoundingClientRect().top))
await p.evaluate(()=>{
 timerMode('full')
 const s=JSON.parse(state)
 delete s.timer
 s.queue.push({label:'Timer',timer:true,chain:[],tone:0,snooze:0})
 state=JSON.stringify(s)
 syncRise()
})
assert.deepEqual(await p.evaluate(()=>[ring,viewMode,window.full]),[true,'normal',false])
await p.evaluate(()=>{finish();draw(0)})
console.log('Full-screen, pop-up, dragging, rotation, pause/resume, simulated PiP and expiry passed')
await p.click('.row [role=switch]')
await p.evaluate(()=>{
let s=JSON.parse(state);if(!s.alarms[0].due)throw Error('no schedule')
s.queue.push({...s.alarms[0]});state=JSON.stringify(s);syncRise()
})
await p.screenshot({path:shots+'/rings.png'})
await p.evaluate(()=>{
let input=$('#board input');input.value=$('#instruction').textContent.split(' =')[0].split(' + ').reduce((s,x)=>s+Number(x),0)
input.form.requestSubmit()
})
assert.deepEqual(await p.evaluate(()=>[JSON.parse(state).queue.length,ringing]),[0,false])
const result=await p.evaluate(()=>{
 const check=v=>{if(!v)throw Error("Backup test failed")}
 edit(1)
 check($('#tone').options.length===9)
 for(let i=0;i<9;i++){
  $('#tone').value=i
  const b=$('#tone').nextElementSibling
  b.click();check(window.sample===i);b.click();check(window.sample===-1)
 }
 $('#editor').requestSubmit()
 check(alarms[1].tone===8)
 const s=JSON.parse(state)
 delete s.queue
 s.alarms.forEach(a=>{delete a.id;delete a.due})
 s.alarms[0].label='Wake 🌞'
 s.alarms[0].tone=6
 s.theme='oled';s.timerTone=5
 const encoded=()=>btoa(String.fromCharCode(...new TextEncoder().encode(JSON.stringify({version:1,format:'rise-backup',created:Date.now(),state:s}))))
 const good=encoded()
 settings()
 const before=state
 s.alarms[0].tone=22
 reviewBackup(encoded());check(!candidate&&state===before);dlg.close()
 reviewBackup(good);check(candidate&&state===before)
 dlg.close();check(state===before)
 data.timer={left:60000};save()
 reviewBackup(good);restoreBackup()
 check(alarms[0].label==='Wake 🌞'&&alarms[0].tone===6&&alarms[1].tone===8&&alarms[1].due>Date.now())
 check(data.timer.left===60000&&mode==='oled'&&data.timerTone===5)
 return 'Ringtone selection, preview controls, rejected import, cancel, and confirmed restore passed'
})
console.log(result)
assert.deepEqual(errors,[])
console.log('Permission setup, alarm toggle, incoming alarm, challenge and dismissal passed')
}finally{await browser.close()}
})()
