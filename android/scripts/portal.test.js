const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const source = fs.readFileSync(require('node:path').join(__dirname, 'portal.js'), 'utf8');
const host = 'https://www.getmybalance.com';
const visible = () => [{}];
function fixture(origin = host) {
  const events = [];
  let presses = 0;
  let fields = [];
  let token = true;
  const form = {
    action: host + '/Card/Lookup',
    method: 'post',
    querySelector: () => token ? {} : null,
    querySelectorAll: () => [{disabled:false, textContent:'Look Up Card', click:()=>presses++}],
  };
  const makeInput = () => ({form, value:'', getClientRects:visible, dispatchEvent:event=>events.push(event.type)});
  const card = makeInput();
  const code = makeInput();
  const document = {
    getElementById: id => ({PrintText:card, SecurityCode:code})[id],
    querySelectorAll: () => fields,
  };
  const window = {};
  window.top = window;
  const portal = vm.runInNewContext(source, {
    document, location:{origin,href:origin+'/'}, window, URL, Event
  });
  return {portal, card, code, events,
    presses:()=>presses,
    crossOrigin:()=>{form.action='https://invalid.example/';},
    withoutToken:()=>{token=false;},
    view:(...values)=>{fields=values.map(innerText=>({innerText,getClientRects:visible}));}
  };
}

const setup = fixture();
assert.equal(setup.portal.fill('1234567890123456','001234'), 'submitted');
assert.equal(setup.card.value, '1234567890123456');
assert.equal(setup.code.value, '001234');
assert.deepEqual(setup.events, ['input','change','input','change']);
assert.equal(setup.presses(), 1);
setup.crossOrigin();
assert.equal(setup.portal.fill('1234567890123456','000000'), 'missing');
assert.equal(fixture('https://invalid.example').portal.fill('1234567890123456','001234'), 'missing');
const missingToken = fixture();
missingToken.withoutToken();
assert.equal(missingToken.portal.fill('1234567890123456','001234'), 'missing');
setup.view('Available balance €1.234,56', 'Balance €1.234,56');
assert.equal(setup.portal.readBalance(), '1234.56');
setup.view('Credito residuo EUR 0,00');
assert.equal(setup.portal.readBalance(), '0.00');
setup.view('Available balance €28,40', 'Saldo disponibile €15,90');
assert.equal(setup.portal.readBalance(), '');
setup.view('Available balance USD 30.00', 'Last payment €25,00');
assert.equal(setup.portal.readBalance(), '');
