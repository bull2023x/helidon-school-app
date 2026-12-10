const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const source = fs.readFileSync('src/main/resources/feedback/feedback.js', 'utf8');

function setup(fetchResult) {
  const listeners = {};
  const message = {value: '  ID＝77の試験日を確認してください。  ', setAttribute(){}, removeAttribute(){}, focus(){}};
  const button = {disabled: true, textContent: '送信'};
  const status = {textContent: ''};
  const fields = {access_key: {value:'00000000-0000-4000-8000-000000000000'}, subject:{value:'学校へのご要望'}, from_name:{value:'学校情報'}, botcheck:{checked:false}};
  const captcha = {value:'test-captcha-token'};
  const form = {elements:{namedItem:name=>fields[name]}, querySelector:()=>captcha,
    addEventListener:(event,fn)=>listeners[event]=fn};
  const nodes = {feedbackForm:form, feedbackMessage:message, feedbackSubmit:button, feedbackStatus:status};
  const calls=[];
  const context = {document:{getElementById:id=>nodes[id]}, window:{hcaptcha:{reset(){captcha.value='';}}},
    AbortController, setTimeout, clearTimeout,
    fetch:async (...args)=>{calls.push(args); return fetchResult(...args);}};
  vm.runInNewContext(source, context);
  return {message,button,status,captcha,calls,submit:()=>listeners.submit({preventDefault(){}})};
}

test('successful API acceptance clears the message and submits no user email', async()=>{
  const ui=setup(async()=>({ok:true,status:200,json:async()=>({success:true})}));
  await ui.submit();
  assert.equal(ui.calls.length,1);
  assert.equal(ui.calls[0][0],'https://api.web3forms.com/submit');
  const payload=JSON.parse(ui.calls[0][1].body);
  assert.deepEqual(Object.keys(payload).sort(),['access_key','botcheck','from_name','h-captcha-response','message','subject'].sort());
  assert.equal(payload.message,'ID＝77の試験日を確認してください。');
  assert.equal(ui.message.value,'');
  assert.match(ui.status.textContent,/受け付けました/);
});

test('API rejection or quota limit never reports success or deletes the message', async()=>{
  for (const response of [{ok:false,status:429},{ok:false,status:400},{ok:true,status:200}]) {
    const ui=setup(async()=>({...response,json:async()=>({success:false,message:'untrusted response'})}));
    const original=ui.message.value;
    await ui.submit();
    assert.equal(ui.message.value,original);
    assert.doesNotMatch(ui.status.textContent,/受け付けました|untrusted response/);
    assert.equal(ui.button.disabled,false);
  }
});

test('network ambiguity preserves text and warns that it may already have arrived', async()=>{
  const ui=setup(async()=>{throw Error('network failure');});
  const original=ui.message.value;
  await ui.submit();
  assert.equal(ui.message.value,original);
  assert.match(ui.status.textContent,/既に届いている場合/);
});

test('blank input and missing captcha cannot send, and in-flight submissions cannot duplicate', async()=>{
  const invalid=setup(async()=>{throw Error('must not fetch');});
  invalid.message.value='   ';
  await invalid.submit();
  invalid.message.value='有効な本文'; invalid.captcha.value='';
  await invalid.submit();
  assert.equal(invalid.calls.length,0);
  let resolve;
  const ui=setup(()=>new Promise(r=>resolve=r));
  const pending=ui.submit();
  await ui.submit();
  assert.equal(ui.calls.length,1);
  resolve({ok:true,status:200,json:async()=>({success:true})});
  await pending;
});
