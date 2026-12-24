// Frames are drawn at half the rawimg size. Keep the corners inside the
// caller's nine-slice cuts. Only flat bands cross the stretchable centre.
import { Tile, clear, ramp } from './pixel-tile.mjs';

const coast = {
  metal:ramp('0e162c 1c2b48 335473 477e9b 67abba 98d9d4 d7f4dc'),
  jewel:ramp('0d2138 19496a 21869b 44c2c2 a0f4dd'),
  field:ramp('101c35 192944 223856 2b4666 365777 427591 5198a5'),
};
const ember = {
  metal:ramp('200e20 4b1927 77302a ab512c d88337 f5bb52 ffe899'),
  jewel:ramp('2a0b20 711431 b21e37 eb4042 ff9b64'),
  field:ramp('210f22 341227 4a1427 62172b 7f1b2c a52635 c5443e'),
};
const amber=ramp('201428 583031 955029 ce7a32 f3ab44 ffda74 fff1ac');
const menuFields=new Set([
  'Panel','MultiplayerPanel','CreationPopup','Title','MultiplayerTitle','Button','PauseButton',
  'MultiplayerButton','CreationOption','CreationRow','SelectionNormal','SelectionSelected',
  'CreationOptionSelected','PreviewFrame','PreviewSelected','Stat','SwitchOn','Row','MultiplayerRow',
  'MultiplayerTab','ToggleOff','ToggleOn','EditorActionGreen','EditorActionTeal','EditorActionUnbound',
  'EditorButton','EditorPressed','EditorToolButton','EditorSelected'
]);
const slotColors={
  SlotGreen:['#21474c','#3f5140'],SlotTeal:['#17415c','#28394a'],SlotPink:['#4e355c','#622239'],
  SlotPurple:['#383263','#3b2043'],SlotShop:['#57403a','#703b24'],SlotFavorite:['#614933','#692a26'],
  SlotNew:['#245564','#514024'],SlotOccupied:['#315573','#6a1e31'],Slot:['#243c5d','#44162a'],
  Tool:['#315277','#631829']
};

// The list has its own recessed value wells, tool faces and tab states.
// Use short end caps so a 32 px high field can stretch without smearing.
const settingsFields=new Set(['Panel','Title','CreationPopup','CreationRow','Row','Button',
  'CreationOption','PreviewSelected','SwitchOn','ToggleOff']);
function settingsPanel(n,k,red) {
  const t=new Tile(n),{metal:m,field:f,jewel:j}=red?ember:coast;
  const title=k==='Title', outer=k==='Panel'||k==='CreationPopup', row=k==='CreationRow';
  const well=k==='Row',tab=k==='PreviewSelected',on=k==='SwitchOn',off=k==='ToggleOff';
  const rim=tab?amber:on?coast.jewel:off?ember.jewel:m;
  const inset=well||row||outer,cut=title?7:outer?5:row||tab?4:3;
  const fill=on?(red?'#345046':'#145354'):off?(red?'#671c2d':'#4c2b42'):
    outer||well?f[0]:row?f[1]:title||tab?f[4]:k==='Button'?f[3]:f[2];
  t.box(0,cut,m[0]);t.box(1,cut-1,rim[tab?5:on||off||title?4:outer?3:2]);
  t.box(2,Math.max(0,cut-2),m[1]);t.box(3,Math.max(0,cut-3),fill);
  const edge=title?10:outer||row?6:4;
  t.rect(edge,1,n-2*edge,1,rim[tab?6:inset&&!outer?2:4]);
  t.rect(edge,3,n-2*edge,1,inset?f[0]:on||off?rim[2]:f[5]);
  t.rect(edge,n-4,n-2*edge,1,inset?f[2]:f[1]);
  if(row) {
    t.rect(2,6,1,n-12,m[3]);
    t.rect(3,6,1,n-12,m[2]);
  }
  if(tab||on||off)t.rect(4,n-3,n-8,1,rim[tab?5:3]);
  for(const right of [false,true])for(const bottom of [false,true]) {
    if(title) {
      // Twin arrowheads on blue steel, swept gilt prongs on red enamel.
      const motif=red?
        ['......0000','....005655','...0654321','..06421111','.0641...10','.0531..21.','0541..31..','0431031...','032031....','0210......']:
        ['......0000','....005554','...0544321','..05411110','.0541.....','.0431..21.','0431..32..','0321032...','021032....','0110......'];
      t.stamp(0,0,motif,m,right,bottom);
    } else if(outer) {
      t.stamp(0,0,red?['....00','..0565','.06531','.54121','053a1.','04211.']:
        ['....00','..0544','.05431','.431..','042a1.','0311..'],{...m,a:j[4]},right,bottom);
    } else if(row){
      t.stamp(0,0,red?['...000','..0432','.04321','0321..','021...','021...']:
        ['...000','..0332','.04321','0321..','021...','021...'],m,right,bottom);
    } else {
      t.stamp(0,0,['..00','.043','0321','021.'],rim,right,bottom);
    }
  }
  return t;
}

function pauseRow(n,red) {
  const t=new Tile(n),{metal:m,field:f,jewel:j}=red?ember:coast;
  t.box(0,4,m[0]);t.box(1,3,m[3]);t.box(2,2,m[1]);t.box(3,1,f[2]);
  t.rect(6,1,n-12,1,m[4]);t.rect(6,3,n-12,1,f[4]);
  t.rect(6,n-4,n-12,1,f[1]);t.rect(6,n-2,n-12,1,m[2]);
  for(const x of [false,true])for(const y of [false,true])
    t.stamp(0,0,red?['....00','..0056','.06543','.05311','0541a1','04311.']:
      ['....00','..0055','.05432','.04311','0431a1','03211.'],{...m,a:j[4]},x,y);
  return t;
}

function panel(n,k,red) {
  const t=new Tile(n), {metal:m,jewel:j,field:f}=red?ember:coast;
  const title=/Title$/.test(k), back=/Panel$|Popup$/.test(k);
  const inset=k==='Stat'||k==='PreviewFrame';
  const selected=/Selected$|SwitchOn|ToggleOn/.test(k);
  const pressed=k==='EditorPressed', card=k==='SelectionNormal'||k==='SelectionSelected';
  const row=/Row$/.test(k);
  const flat=k==='Stat'||row;
  const raised=title||back||card||k==='PreviewFrame';
  const rim=selected||pressed?amber:m;
  const base=k==='EditorActionGreen'||k==='SwitchOn'||k==='ToggleOn'?(red?'#41513a':'#25605c'):
    k==='EditorActionTeal'?(red?'#682343':'#1d515f'):k==='ToggleOff'?(red?'#671928':'#5b334a'):
    k==='EditorActionUnbound'?f[1]:pressed?f[6]:inset||back?f[0]:
    title?f[4]:selected?f[red?4:3]:card||row?f[1]:k==='EditorToolButton'?f[4]:f[2];
  const cut=flat?2:raised?(red?5:4):3;
  t.box(0,cut,m[0]);t.box(1,cut-1,rim[pressed?6:selected?5:flat?2:raised?3:2]);
  t.box(2,Math.max(0,cut-2),m[1]);t.box(3,Math.max(0,cut-3),base);
  // Inset fields cast their shadow at the top, buttons catch the light there.
  const start=raised?6:4;
  t.rect(start,1,n-2*start,1,rim[inset?2:selected?6:raised?4:flat?2:3]);
  t.rect(start,3,n-2*start,1,back||inset||pressed?m[0]:selected?f[5]:row?f[2]:title?f[5]:f[3]);
  t.rect(start,n-4,n-2*start,1,inset?f[2]:pressed?f[4]:f[1]);
  if(flat) {
    t.rect(1,3,1,n-6,m[1]);
    if(k==='Stat')t.rect(3,n-2,n-6,1,m[2]);
    return t;
  }
  // Folded steel endcaps for PC. The crimson frame has split hooked tips.
  const caps=red?
    ['....000000','...0566543','..06543210','.063100...','0541a1....','0641b1....','053011....','0420......','031.......','020.......']:
    ['....00000','..0055543','.06443321','.053110..','0541a1...','0431b1...','032100...','022......','011......'];
  const accents={...rim,a:j[4],b:j[2]};
  for(const right of [false,true])for(const bottom of [false,true]){
    if(raised && !inset && n>=26) {
      const compact=k==='CreationPopup';
      const motif=compact?['...000','..0554','.05431','0431..','031...','021...']:
        title||back||selected?caps: ['....000','..00443','.043321','.03210.','0431...','032....','021....'];
      t.stamp(0,0,motif,accents,right,bottom);
      if(title||back&&!compact){
        // An enamel rivet held by split prongs, or an angled steel clasp.
        t.stamp(2,2,red?['.3210...','4310....','21a10...','10bb10..','..1b10..','...010..','....01..','.....0..']:
          ['.3210..','4310...','21a10..','10bb10.','..1110.','...00..'],accents,right,bottom);
      }
    } else {
      t.stamp(0,0,red?['..00','.054','0521','031.']:['..00','.045','0421','021.'],accents,right,bottom);
    }
  }
  if(selected&&card){
    t.rect(2,10,2,n-20,rim[4]);t.rect(4,10,1,n-20,rim[1]);
    t.rect(n-3,10,1,n-20,rim[3]);
  }
  if(!raised && (selected||pressed)){
    t.rect(4,n-3,n-8,1,rim[pressed?4:5]);
    t.rect(2,4,1,n-8,j[3]);
  }
  return t;
}

function slot(k,red) {
  const t=new Tile(26), {metal:m,field:f,jewel:j}=red?ember:coast;
  const active=k.endsWith('Selected'),favorite=k.startsWith('SlotFavorite'),fresh=k==='SlotNew';
  const tool=k.startsWith('Tool')||k==='TabSelected';
  const outline=k==='ToolOutline', rim=active||outline||favorite?amber:m;
  const field=slotColors[k]?.[red?1:0]??(active?f[4]:f[2]);
  const cut=red?4:3;
  t.box(0,cut,m[0]);t.box(1,cut-1,rim[active||outline?5:favorite?4:2]);
  t.box(2,cut-2,m[1]);t.box(3,1,outline?clear:field);
  if(!outline) {
    t.rect(6,1,14,1,rim[active?5:favorite||tool?4:3]);
    t.rect(1,6,1,14,rim[active?5:favorite?4:3]);
    t.rect(4,3,18,1,tool?f[4]:f[0]);t.rect(3,4,1,18,tool?f[3]:f[1]);
    t.rect(4,22,18,1,tool?f[1]:f[3]);
    t.rect(22,4,1,18,tool?f[0]:f[2]);
  }
  // Leave the inner 18x18 unobstructed for live equipment and stack counts.
  const corner=red?['...000','..0543','.05321','0431..','032...','021...']:
    ['..000','.0443','04311','031..','021..'];
  for(const right of [false,true])for(const bottom of [false,true]){
    const colors=active||favorite||outline?rim:corner.map((_,i)=>rim[Math.max(0,i-(tool?0:1))]);
    t.stamp(0,0,corner,colors,right,bottom);
  }
  if(active||outline) {
    t.rect(6,1,14,1,rim[6]);t.rect(1,6,1,14,rim[5]);
    t.rect(6,24,14,1,rim[4]);t.rect(24,6,1,14,rim[4]);
    for(const right of [false,true])for(const bottom of [false,true])
      t.stamp(1,1,['..665','.65..','65...','4....'],rim,right,bottom);
  }
  if(favorite)t.stamp(9,0,['05555550','05665540','05433440','04300330','030..020'],amber);
  if(fresh)t.stamp(9,0,['...44...','..1441..','12444421','..1441..','...33...'],coast.jewel);
  if(k==='TabSelected')t.stamp(9,0,['.022220.','02344320','.023320.','..0110..'],j);
  return t;
}

function rail(size,red) {
  const {metal:m,field:f}=red?ember:coast;
  const colors=[clear,m[0],m[1],m[2],m[3],m[5],f[0]];
  // 178 x 16 raw pixels. Keep the caps inside the 6 px cut even on wide sliders.
  const [w,h]=size.map(n=>n/2);
  const rows=['0000','0111','1543','1426','1426','1234','0111','0000'];
  const bytes=rows.flatMap(r=>[...r.slice(0,3),...r[3].repeat(w-6),r[2],r[1],r[0]].map(Number));
  if(bytes.length!==w*h)throw Error('Unexpected slider size');
  return [size,[w,h],[['pixels',w,h,colors,Buffer.from(bytes).toString('base64')]]];
}

export function interfaceFrame(group,key,size,red) {
  if(group==='MobileInventory'&&key==='SliderTrack'||group==='MobileMenu'&&key==='EditorSliderTrack')
    return rail(size,red);
  let tile;
  if(group==='MobileInventory' && /^(Slot|Tool|TabSelected)/.test(key))tile=slot(key,red);
  if(group==='MenuChrome'&&key==='PauseButton')tile=pauseRow(size[0]/2,red);
  else if(group==='MenuChrome'&&settingsFields.has(key))tile=settingsPanel(size[0]/2,key,red);
  else if((group==='MobileMenu'||group==='MenuChrome')&&menuFields.has(key))tile=panel(size[0]/2,key,red);
  return tile?[size,[tile.n,tile.n],[tile.op()]]:null;
}
