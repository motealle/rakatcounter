'use strict';
const slug = document.body.dataset.paper;
const bank = slug ? window.DARSKHOON_PAPERS[slug] : window.DARSKHOON;
const $ = (id) => document.getElementById(id);
const fa = new Intl.NumberFormat('fa-IR',{maximumFractionDigits:2});
const num = (x) => fa.format(x);
const key = `darskhoon:${bank.id}`;
const miniIds = [1,5,7,15,20];
const labels = ['الف','ب','پ','ت','ث','ج'];
const figures = {
  pores: () => {
    const large=Array.from({length:12},(_,i)=>[17+(i%4)*22,39+Math.floor(i/4)*22]);
    const small=Array.from({length:6},(_,i)=>[28+(i%3)*22,50+Math.floor(i/3)*22]);
    const grains=(coords,css)=>coords.map(([x,y])=>`<i class="${css}" style="--x:${x}%;--y:${y}%"></i>`).join('');
    return `<figure class="figure"><div class="pore-compare" role="img" aria-label="دو نمونهٔ خاک. در نمونهٔ ب ذرات ریز بین دانه‌های درشت قرار دارند."><div class="pore-box">الف${grains(large,'')}</div><div class="pore-box">ب${grains(large,'')}${grains(small,'small')}</div></div><figcaption>بازطراحی سادهٔ الگوی دانه‌ها و فضاهای خالی</figcaption></figure>`;
  },
  ruler: () => `<figure class="figure"><div class="ruler" dir="ltr" role="img" aria-label="خط‌کش از صفر تا دوازده سانتی‌متر. انتهای قطعه روی سومین درجه فرعی بعد از ده است."><div class="ruler-object"></div><div class="tick-row">${Array.from({length:121},(_,i)=>`<i class="${i%10===0?'major':''}">${i%10===0?`<b>${num(i/10)}</b>`:''}</i>`).join('')}</div></div><figcaption>درجه‌های خط‌کش بر حسب سانتی‌مترند.</figcaption></figure>`,
  coast: () => '<figure class="figure"><div class="coast-image" role="img" aria-label="تصویرسازی از کنارهٔ کم‌شیب شنی و ساحل پرتگاهی سنگی"></div><figcaption>دو شکل متفاوت ساحل در یک تصویرسازی.</figcaption></figure>',
  particles: () => {
    const dots = (values)=>values.map(([x,y,lit])=>`<i class="${lit?'light':''}" style="left:${x}%;top:${y}%"></i>`).join('');
    const grid=Array.from({length:12},(_,i)=>[30+(i%4)*13,44+Math.floor(i/4)*17]);
    const ring=Array.from({length:8},(_,i)=>[50+21*Math.cos(i*Math.PI/4),61+22*Math.sin(i*Math.PI/4),true]);
    return `<figure class="figure"><div class="particle-row" role="img" aria-label="کارت الف شبکهٔ ذره‌های هم‌نوع، کارت ب حلقهٔ هشت اتم، کارت پ سه اتم با دو نوع متفاوت"><div class="particle">الف${dots(grid)}</div><div class="particle">ب${dots(ring)}</div><div class="particle">پ${dots([[28,61,true],[50,61],[72,61,true]])}</div></div><figcaption>مدل‌های سادهٔ ذره‌ای</figcaption></figure>`;
  },
  chart: () => '<figure class="figure"><div class="chart-visual" role="img" aria-label="خط نمودار از چپ به راست بالا می‌رود. محور افقی درصد رس است."><small>درصد رس</small></div><figcaption>با افزایش درصد رس، مقدار ویژگی روی محور عمودی افزایش پیدا می‌کند.</figcaption></figure>'
};
function escape(s) {
  return String(s ?? '').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
}
function loadAttempt() {
  try {
    const a=JSON.parse(localStorage.getItem(key));
    if(a && ['full','mini'].includes(a.mode) && ['taking','submitted'].includes(a.status) &&
      Array.isArray(a.answers) && Number.isInteger(a.index)) return a;
  }catch{}
  return null;
}
let attempt=loadAttempt();
let persistence=true;
function persist() {
  try{localStorage.setItem(key,JSON.stringify(attempt));}
  catch{persistence=false;}
}
function selection(mode=attempt?.mode) {
  return mode==='mini'?bank.questions.filter(q=>miniIds.includes(q.id)):bank.questions;
}
function answers(q) {
  return attempt.answers[q.id] || [];
}
function answered(value) {
  return Number.isInteger(value)||typeof value==='string'&&value.trim().length>0;
}
function done(q) {
  return q.parts.every((p,i)=>answered(answers(q)[i]));
}
function offered(q) {
  return q.parts.some((p,i)=>answered(answers(q)[i]));
}
function points(p) {
  return num(p/4);
}
function gradeNumber(raw) {
  const fixed=String(raw??'').trim()
    .replace(/[۰-۹]/g,c=>String(c.charCodeAt(0)-1776))
    .replace(/[٠-٩]/g,c=>String(c.charCodeAt(0)-1632))
    .replace(/[٫،,/]/g,'.').replace(/−/g,'-');
  if(!/^[+-]?(?:\d+(?:\.\d+)?|\.\d+)$/.test(fixed))return NaN;
  return Number(fixed);
}
function correct(part,value){
  if(part.kind==='pick')return value===part.correct;
  if(part.kind==='number')return Math.abs(gradeNumber(value)-part.answer)<0.0000001;
  return false;
}
function scrollTitle(id){
  $(id)?.focus({preventScroll:true});
  window.scrollTo({top:0,behavior:'instant'});
}
function modeLabel(mode){
  return bank.label || (mode==='mini'?'آزمونک علوم هفتم':'آزمون نوبت اول علوم هفتم');
}
function ask(title,message, actionLabel, callback){
  const dialog=$('confirm-dialog');
  $('dialog-title').textContent=title;
  $('dialog-message').textContent=message;
  $('confirm-action').textContent=actionLabel;
  dialog.returnValue='cancel';
  dialog.addEventListener('close',()=>{if(dialog.returnValue==='confirm')callback();},{once:true});
  dialog.showModal();
}
function begin(mode) {
  if(attempt?.status==='taking'&&attempt.mode===mode){go('exam');return;}
  const create=()=>{
    attempt={mode,status:'taking',index:0,answers:[],review:{},started:Date.now()};
    persist();
    go('exam');
  };
  if(attempt){
    const message=attempt.status==='taking'?'پاسخ‌های آزمون فعلی در همین مرورگر با تلاش جدید جایگزین می‌شوند.':'کارنامهٔ آخر در همین مرورگر با تلاش جدید جایگزین می‌شود.';
    ask('شروع تلاش جدید',message,'شروع',create);
    return;
  }
  create();
}
function identifyRoute() {
  const hash=location.hash.slice(1);
  return hash==='exam'||hash==='result'?hash:'home';
}
function go(route) {
  const hash=route==='home'?'#':'#'+route;
  if(location.hash!==hash)history.pushState(null,'',hash);
  render();
}
function renderHome(){
  const taking=attempt?.status==='taking';
  $('start-full').innerHTML=`${taking&&attempt.mode==='full'?'ادامهٔ آزمون':slug?'شروع آزمون':'آزمون خراسان رضوی'} <span aria-hidden="true">←</span>`;
  if($('start-mini'))$('start-mini').textContent=taking&&attempt.mode==='mini'?'ادامهٔ آزمونک':'آزمونک ۵ سؤالی';
}
function render() {
  let route=identifyRoute();
  if(route==='exam'&&(!attempt||attempt.status!=='taking'))route=attempt?.status==='submitted'?'result':'home';
  for(const name of ['home','exam','result'])$(name).hidden=name!==route;
  for(const [id,isCurrent] of [['home-link',route!=='result'],['report-link',route==='result']]){
    if(isCurrent)$(id).setAttribute('aria-current','page');else $(id).removeAttribute('aria-current');
  }
  if(route==='home'){
    renderHome();
    if(location.hash==='#samples'&&$('samples')){
      $('samples-title').focus({preventScroll:true});
      $('samples').scrollIntoView();
    }else if(location.hash!=='#main')scrollTitle('home-title');
  }
  else if(route==='exam'){renderExam();scrollTitle('question-title');}
  else{renderResults();scrollTitle('result-title');}
}
function inputMarkup(q,p,index) {
  const value=answers(q)[index];
  const label=escape(p.label);
  const title=`<legend>${label}</legend>`;
  if(p.kind==='pick'){
    return `<fieldset class="part">${title}<div class="choices">${p.choices.map((c,j)=>`<label class="choice"><input type="radio" name="part-${index}" data-part="${index}" value="${j}" ${value===j?'checked':''}><span aria-hidden="true" class="letter">${labels[j]}</span><span>${escape(c)}</span></label>`).join('')}</div></fieldset>`;
  }
  if(p.kind==='number'){
    return `<fieldset class="part">${title}<div class="number-row"><input type="text" inputmode="decimal" dir="ltr" aria-label="${label}" maxlength="18" class="typed typed-number" placeholder="مثلاً ۲٫۵" data-part="${index}" value="${escape(value)}"><span>${escape(p.unit)}</span></div></fieldset>`;
  }
  return `<fieldset class="part">${title}<textarea class="typed" aria-label="${label}" maxlength="650" data-part="${index}" placeholder="پاسخ خودت را اینجا بنویس…">${escape(value)}</textarea></fieldset>`;
}
function jump(index) {
  attempt.index=Math.min(Math.max(index,0),selection().length-1);
  persist();
  renderExam();
  scrollTitle('question-title');
}
function updateProgress(){
  const items=selection();
  $('exam-progress').value=items.filter(done).length;
  $('exam-count').textContent=`${num(items.filter(done).length)} از ${num(items.length)} سؤال کامل`;
  $('save-hint').textContent=persistence?'پاسخ‌ها در همین مرورگر ذخیره می‌شوند.':'ذخیره در این مرورگر فعال نیست. تا پایان آزمون صفحه را باز نگه دار.';
  for(const [i,q] of items.entries()){
    const btn=$('jump-'+i);
    btn.classList.toggle('is-done',done(q));
    btn.classList.toggle('is-some',offered(q)&&!done(q));
    btn.setAttribute('aria-label',`سؤال ${num(i+1)}، ${done(q)?'کامل':offered(q)?'نیمه‌کامل':'بدون پاسخ'}`);
  }
}
function renderExam() {
  const items=selection();
  const i=Math.min(Math.max(attempt.index,0),items.length-1);
  const q=items[i];
  const finish=i===items.length-1;
  $('exam').innerHTML=`<div class="exam-layout"><article class="question"><div class="row"><span class="topic">${escape(q.topic)}</span><span class="points">سؤال ${num(i+1)} از ${num(items.length)} · ${points(q.parts.reduce((n,p)=>n+p.points,0))} نمره</span></div>
  <h1 id="question-title" tabindex="-1">${escape(q.title)}</h1><p class="stem">${escape(q.stem)}</p>${q.figure?figures[q.figure]():''}
  <div id="question-inputs">${q.parts.map((p,j)=>inputMarkup(q,p,j)).join('')}</div>
  <div class="toolbar"><button type="button" id="prev-question" class="ghost" ${i===0?'disabled':''}>→ قبلی</button><button type="button" class="primary" id="next-question">${finish?'تحویل آزمون':'سؤال بعدی ←'}</button></div>
  </article><aside class="exam-side" aria-label="وضعیت آزمون"><h2>${modeLabel(attempt.mode)}</h2><p id="exam-count"></p><progress class="meter" id="exam-progress" max="${items.length}" aria-label="سؤال‌های کامل"></progress>
  <div class="question-grid">${items.map((item,j)=>`<button type="button" id="jump-${j}" data-jump="${j}" ${i===j?'aria-current="step"':''}>${num(j+1)}</button>`).join('')}</div><p id="save-hint"></p><button class="ghost" type="button" id="finish-early">تحویل آزمون</button></aside></div>`;
  $('question-inputs').addEventListener('input',event=>{
    const input=event.target;
    if(!input.matches('[data-part]'))return;
    const row=attempt.answers[q.id] ||= [];
    row[Number(input.dataset.part)]=input.type==='radio'?Number(input.value):input.value;
    persist();
    updateProgress();
  });
  $('prev-question').onclick=()=>jump(i-1);
  $('next-question').onclick=()=>finish?submit():jump(i+1);
  $('finish-early').onclick=submit;
  $('exam').querySelectorAll('[data-jump]').forEach(b=>{b.onclick=()=>jump(Number(b.dataset.jump));});
  updateProgress();
}
function submit() {
  const missing=selection().filter(q=>!done(q)).length;
  const message=missing?`${num(missing)} سؤال هنوز پاسخ کامل ندارد. بعد از تحویل، پاسخ‌ها وارد کارنامه می‌شوند.`:'پاسخ‌ها برای تصحیح وارد کارنامه می‌شوند.';
  ask('آزمون را تحویل می‌دهی؟',message,'تحویل و دیدن کارنامه',()=>{
    attempt.status='submitted';attempt.finished=Date.now();
    persist();go('result');
  });
}
function rubricKey(q,i){return `${q.id}-${i}`;}
function resultStats(){
  let objective=0,available=0,written=0,writtenMax=0,remaining=0;
  for(const q of selection()){
    for(const [i,p] of q.parts.entries()){
      const value=answers(q)[i];
      if(p.kind==='write'){
        writtenMax+=p.points;
        if(!answered(value))continue;
        const checked=attempt.review?.[rubricKey(q,i)];
        if(!checked)remaining++;
        else written+=checked.filter(Boolean).length*p.points/p.rubric.length;
      }else{
        available+=p.points;
        if(correct(p,value))objective+=p.points;
      }
    }
  }
  return {objective,available,written,writtenMax,remaining};
}
function updateScore(){
  const s=resultStats();
  $('auto-score').textContent=`${points(s.objective)} از ${points(s.available)}`;
  $('written-score').textContent=`${points(s.written)} از ${points(s.writtenMax)}`;
  $('overall').textContent=s.remaining
    ?`${num(s.remaining)} پاسخ تشریحی در انتظار خودارزیابی است.`
    :`نمرهٔ کل با خودارزیابی: ${points(s.objective+s.written)} از ${points(s.available+s.writtenMax)}`;
}
function reviewPart(q,p,i) {
  const value=answers(q)[i];
  const user=p.kind==='pick'?p.choices[value]:value;
  const given=answered(value)?escape(user):'—';
  const header=`<p><strong>${escape(p.label)}</strong></p><p class="quiet">پاسخ تو: ${given}</p>`;
  if(p.kind!=='write'){
    const model=p.kind==='pick'?p.choices[p.correct]:num(p.answer)+' '+p.unit;
    return `<div class="review-answer">${header}<p class="${correct(p,value)?'correct':'wrong'}">پاسخ درست: ${escape(model)}</p></div>`;
  }
  const id=rubricKey(q,i);
  const checks=attempt.review?.[id]||[];
  return `<div class="review-answer">${header}<p class="model">پاسخ نمونه: ${escape(p.model)}</p>${answered(value)?`<fieldset class="part rubric" data-rubric="${id}"><legend>کدام بخش در پاسخ تو هست؟</legend>${p.rubric.map((r,j)=>`<label class="criterion"><input type="checkbox" ${checks[j]?'checked':''}> ${escape(r)}</label>`).join('')}<button type="button" class="ghost" data-save-review="${id}">${attempt.review?.[id]?'بروزرسانی خودارزیابی':'ثبت خودارزیابی'}</button></fieldset>`:''}</div>`;
}
function reviewRow(q,i){
  const outcome=q.parts.every((p,j)=>correct(p,answers(q)[j]))
    ?'<span class="outcome correct">درست</span>'
    :q.parts.some(p=>p.kind==='write')?'<span class="outcome open">تشریحی</span>':'<span class="outcome">قابل مرور</span>';
  return `<details class="review"><summary>${num(i+1)}. ${escape(q.title)} ${outcome}</summary><div class="review-body">${q.parts.map((p,j)=>reviewPart(q,p,j)).join('')}<p class="model">${escape(q.explain)}</p><p class="quiet">برگهٔ مبنا: صفحهٔ ${num(q.page)}، پرسش ${num(q.id)}</p></div></details>`;
}
function renderResults(){
  if(attempt?.status!=='submitted'){
    $('result').innerHTML='<div class="panel empty"><div><h1 id="result-title" tabindex="-1">هنوز کارنامه نداری</h1><p>با تحویل اولین آزمون، نتیجه و پاسخ‌نامه اینجا می‌آیند.</p><a href="#">رفتن به آزمون‌ها ←</a></div></div>';
    return;
  }
  const list=selection();
  const weak=[...new Set(list.filter(q=>q.parts.some((p,i)=>p.kind!=='write'&&!correct(p,answers(q)[i]))).map(q=>q.topic))];
  $('result').innerHTML=`<div class="result-layout"><article class="results-main"><span class="topic">${modeLabel(attempt.mode)}</span><h1 id="result-title" tabindex="-1">کارنامهٔ تو</h1>
  <div class="scorecards"><div class="score"><b id="auto-score"></b><span>نمرهٔ تصحیح خودکار</span></div><div class="score"><b id="written-score"></b><span>نمرهٔ تشریحی با خودارزیابی</span></div></div><p id="overall" class="alert" aria-live="polite"></p>
  <div>${list.map(reviewRow).join('')}</div></article>
  <aside class="result-side"><h2>برای دور بعد</h2><p>${weak.length?'این مباحث در پاسخ‌های تستی یا عددی جای تمرین دارند.':'پاسخ‌های خودکار این تلاش کامل و درست‌اند.'}</p>${weak.length?`<ul>${weak.map(t=>`<li>${escape(t)}</li>`).join('')}</ul>`:''}<button type="button" class="ghost" id="return-home">آزمون‌ها ←</button></aside></div>`;
  updateScore();
  $('return-home').onclick=()=>{if(slug)location.href='./#samples';else go('home');};
  $('result').querySelectorAll('[data-save-review]').forEach(b=>b.onclick=()=>{
    const id=b.dataset.saveReview;
    const checks=b.closest('fieldset').querySelectorAll('input');
    (attempt.review ||= {})[id]=Array.from(checks,c=>c.checked);
    persist();
    b.textContent='بروزرسانی خودارزیابی';
    updateScore();
  });
}
$('source-link').href=bank.source.url;
$('start-full').onclick=()=>begin('full');
if($('start-mini'))$('start-mini').onclick=()=>begin('mini');
if(bank.source.note&&$('source-note')){
  $('source-note').textContent=bank.source.note;
  $('source-note').hidden=false;
}
window.addEventListener('hashchange',render);
window.addEventListener('popstate',render);
render();
