import gzip
from pathlib import Path
import shutil

android = Path(__file__).resolve().parents[1]
wallet = (android.parent / 'test/index.html').read_text(encoding='utf-8')
assets = android / 'app/src/main/assets'
assets.mkdir(parents=True, exist_ok=True)

def replace(old, new):
    global wallet
    if wallet.count(old) != 1:
        raise ValueError(f'Expected one wallet insertion point: {old[:80]}')
    wallet = wallet.replace(old, new, 1)

policy = ("default-src 'self'; script-src 'self' 'unsafe-inline' 'wasm-unsafe-eval' blob:; "
          "worker-src 'self' blob:; style-src 'self' 'unsafe-inline'; "
          "img-src 'self' blob: data:; connect-src 'self' blob:; object-src 'none'; "
          "form-action 'none'; base-uri 'none'")
replace('<meta charset="utf-8">', '<meta charset="utf-8">\n<meta http-equiv="Content-Security-Policy" content="' + policy + '">')
replace('Gift card · TEST scansione', 'Gift Card · Android di prova')
replace('giftcards.scan-test.v1', 'giftcards.android-test.v1')
replace('La prima scansione richiede Internet.', 'La scansione funziona sul telefono.')
replace("const OCR_DIST='https://cdn.jsdelivr.net/npm/tesseract.js@5.1.1/dist/';", "const OCR_DIST=new URL('./ocr/',location.href).href;")
replace("      workerPath:OCR_DIST+'worker.min.js',", "      workerPath:OCR_DIST+'worker.min.js',\n      corePath:OCR_DIST+'core/',\n      langPath:OCR_DIST,\n      gzip:false,")
replace("if(/Android/i.test(navigator.userAgent)){", "if(!window.NativeWallet&&/Android/i.test(navigator.userAgent)){")
replace("""  '<div id="copyStatus" class="hint" role="status" aria-live="polite"></div>'+""",
        """  (window.NativeWallet?'<div class="acts"><button type="button" class="pri" id="lookupNative" disabled>Verifica saldo</button></div>':'')+
  '<div id="copyStatus" class="hint" role="status" aria-live="polite"></div>'+""")
replace("  let side,number='',code='',copyTimer;",
        "  const lookup=$('#lookupNative');\n  let side,number='',code='',copyTimer,lookupPending=false;")
replace('  function updateCopyButtons(){',
        '''  if(lookup){
    lookup.onclick=()=>{
      if(!number||!code||lookupPending)return;
      lookupPending=true;
      updateCopyButtons();
      window.NativeWallet.onmessage=event=>{
        window.NativeWallet.onmessage=null;
        if(!dlg.open||!lookup.isConnected)return;
        lookupPending=false;
        updateCopyButtons();
        const result=JSON.parse(event.data);
        if(!result.amount){
          copyStatus.textContent=result.message||'Il saldo va verificato sul portale.';
          return;
        }
        const amount=Number(result.amount);
        if(!Number.isFinite(amount)||amount<0)return;
        const input=$('#fSa');
        if(input){
          input.value=amount.toFixed(2).replace('.',',');
        }else{
          const id=$('#f').dataset.cardId;
          const card=state.cards.find(item=>item.id===id);
          if(!card)return;
          snap();
          card.saldo=amount;
          card.aggiornato=today();
          card.storico=(card.storico||[]).concat({
            d:nowStamp(),tipo:'Saldo verificato',importo:amount,saldo:amount
          });
          save();
          render();
        }
        clearScanCopy();
        copyStatus.textContent='Saldo verificato '+eur(amount)+'.';
      };
      window.NativeWallet.postMessage(JSON.stringify({action:'lookup',number,code}));
    };
  }
  function updateCopyButtons(){
    if(lookup)lookup.disabled=lookupPending||!number||!code;''')
replace("  return '<form id=\"f\">'+", "  return '<form id=\"f\" data-card-id=\"'+esc(c.id||'')+'\">'+")
replace("    showCodePreview(false);\n    front.disabled", "    showCodePreview(false);\n    if(lookup)lookup.disabled=true;\n    front.disabled")
replace("      cancel.hidden=true;", "      cancel.hidden=true;\n      updateCopyButtons();")
replace("$('#xJ').onclick=()=>{const b=", "$('#xJ').onclick=()=>{if(window.NativeWallet){window.NativeWallet.postMessage(JSON.stringify({action:'backup',data:JSON.stringify(state,null,1)}));return}const b=")
(assets / 'index.html').write_text(wallet, encoding='utf-8')
shutil.copyfile(Path(__file__).with_name('portal.js'), assets / 'portal.js')

node = android / 'node_modules'
ocr = assets / 'ocr'
core = ocr / 'core'
core.mkdir(parents=True, exist_ok=True)
for path in ('tesseract.min.js', 'worker.min.js'):
    shutil.copyfile(node / 'tesseract.js/dist' / path, ocr / path)
for path in (node / 'tesseract.js-core').glob('tesseract-core*'):
    if path.suffix in {'.wasm', '.js'}:
        shutil.copyfile(path, core / path.name)
with gzip.open(node / '@tesseract.js-data/eng/4.0.0_best_int/eng.traineddata.gz', 'rb') as traineddata:
    with (ocr / 'eng.traineddata').open('wb') as destination:
        shutil.copyfileobj(traineddata, destination)
shutil.copyfile(node / 'tesseract.js/LICENSE.md', ocr / 'TESSERACT-LICENSE.md')
shutil.copyfile(node / 'tesseract.js-core/LICENSE', ocr / 'TESSERACT-CORE-LICENSE.txt')
