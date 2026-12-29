// One texel represents the same amount of space on the plate, glyph and
// centred joystick knob. The moving knob is half the diameter of the pad.
import { Tile, gold, ruby, steel, clear, ramp } from './pixel-tile.mjs';
import { FACE, icon } from './touch-glyphs.mjs';

function gemPalette(g,r) {
  return {...g,a:r[1],b:r[3],c:r[6],d:r[7],e:r[5],f:r[4]};
}

const trim=ramp('1c0d20 4f1a26 87302a af6022 df9730 f5cb54 ffe991 fff5c8');
const garnet=ramp('260e20 410f22 621125 801529 a52030 c9353b e5544c f59667');
// PC keeps a separate blue stick knob and purple item plate. A pressed
// action and the radial selection use the same yellow feedback.
const enamel={
  teal:ramp('101524 294351 336980 4590a3 4dadbc 79c5cf a7e0e8'),
  green:ramp('132516 284b25 325630 326a2e 4e814a 589042 8bbb65'),
  purple:ramp('121226 292963 38388d 454a9b 5b60af 7881ce 9faee6'),
  stick:ramp('151957 2c3189 373c97 495eab 5974d5 7892e6 a7bcf6'),
  yellow:ramp('1e1905 9d601a edbf49 f9e454 fff174 fffc92 fffed1')
};

export function imprint(tile,mark) {
  const inset=(tile.n-mark.n)/2;
  if(inset<0 || !Number.isInteger(inset))throw Error('Unaligned touch symbol');
  mark.p.forEach((c,j)=>{
    if(c!==clear)tile.put(inset+j%mark.n,inset+Math.floor(j/mark.n),c);
  });
  return tile;
}

// The top and bottom clips break the line of the setting. The centre stays
// flat around the icon so the highlights on the rim never run into it.
export function button(pressed=false) {
  const t=new Tile(FACE), b=trim,r=garnet;
  t.box(1,4,b[0]);t.box(2,4,b[3]);t.box(3,3,b[1]);
  t.box(4,2,r[1]);t.box(5,1,pressed?r[4]:r[2]);
  t.rect(5,21,20,3,pressed?r[5]:r[3]);t.rect(6,24,18,1,pressed?r[6]:r[4]);
  t.rect(6,5,18,1,pressed?r[2]:r[1]);
  for(const flip of [false,true]) {
    const x=flip?26:1;
    t.rect(x,7,3,16,b[0]);t.rect(x+1,7,1,16,b[4]);t.rect(x+1,8,1,6,flip?b[5]:b[6]);
    t.rect(flip?x:x+2,9,1,12,b[2]);
    t.stamp(0,0,[
      '......00000','..000056654','.0665565211','.0653100000',
      '.0530......','004430.....','054320.....','04310......','.010.......'
    ],b,flip);
    t.stamp(0,0,[
      '......00000','...00035440','..065553110','.0653100000','.04210.....',
      '.0530......','.04420.....','.0310......'
    ],b,flip,true);
    t.stamp(9,0,['..0000','056665','553211','010000'],b,flip);
    t.stamp(7,0,['.0000','05654','04421','01000'],b,flip,true);
  }
  t.stamp(12,0,['..00..','.0770.','065540','.0110.'],b);
  t.stamp(11,24,['..0000..','.054450.','061dc150','051eb140','.045540.','..0000..'],
    gemPalette(b,pressed?gold:r));
  return t;
}

export function roundButton(kind='teal') {
  const t=new Tile(FACE),m=enamel[kind];
  for(let y=0;y<FACE;y++) for(let x=0;x<FACE;x++) {
    const d=Math.hypot(x-14.5,y-14.5);
    if(d>14.85)continue;
    const light=x+y<23;
    let v=d>13.75?0:d>12.6?(light?5:1):d>11.55?(light?4:2):3;
    if(d<=11.55&&y>=21)v=2;
    if(d>12.6&&d<=13.75&&x+y<=14)v=6;
    t.put(x,y,m[v]);
  }
  return t;
}

function disc(n,ring=false,red=true) {
  const t=new Tile(n),r=n/2;
  const m=red?garnet:ramp('c5121226 98313d59 92596997 81a3afca 888598c5 a8b8cae8 b8e3e8f2');
  for(let y=0;y<n;y++)for(let x=0;x<n;x++){
    const dx=x+.5-r,dy=y+.5-r,d=Math.hypot(dx,dy),light=dx+dy<-r*.65;
    if(d>r-.12)continue;
    const edge=Math.floor(r-d);
    if(ring&&edge>4)continue;
    let v=edge===0?0:edge===1?(light?5:2):edge===2?(light?6:4):
      edge===3?(light?4:3):edge===4?2:edge<8?3:edge<12?2:1;
    if(!red&&edge>=4)v=3;
    t.put(x,y,m[v]);
  }
  if(red&&!ring&&n===FACE*2)for(const mirror of [false,true]) {
    t.stamp(35,1,['..0.......','..10..0...','..01001...','...0110100',
                  '...1022011','..10..0110','......01..','......10..'],steel,mirror,mirror);
    t.stamp(44,5,['..0......','.010...0.','00110..1.','...011010',
                  '...102210','..10..010','..0...101','.....10..'],steel,mirror,mirror);
  }
  return t;
}

export function joystick(k,red) {
  if(['JoystickPad','JoystickPadOriginal','JoystickBase','PhoneGrapplePad'].includes(k))
    return disc(FACE*2,false,red);
  if(['JoystickFrame','PhoneRadialRing','EditorRadialRing'].includes(k))
    return disc(46,true,red);
  const t=red?disc(FACE):roundButton('stick');
  if(k==='JoystickKnob')return imprint(t,icon(red?'helm':'move',red));
  if(k==='AttackAimOnly')return imprint(t,icon('stickAim',red));
  return t;
}

function panel(n,kind) {
  const t=new Tile(n);
  const raised=kind==='EmoteHeader'||kind==='EmotePanel'||kind==='ChatPanel';
  const slot=kind==='EmoteSlot',open=kind==='MinimapFrame'||kind==='WorldPreviewBorder';
  t.box(0,3,trim[0]);
  t.box(1,2,trim[slot?2:3]);
  t.box(2,2,trim[1]);
  t.box(3,1,open?clear:raised?'#2f1020':'#641324');
  if(!open) {
    t.rect(4,3,n-8,1,'#260c1a');
    if(raised)t.rect(4,n-4,n-8,1,'#431121');
  }
  const cap=raised||open?
    ['..0000','.06654','065310','0530..','041...','030...']:
    ['..000','.0543','04210','031..','020..'];
  for(const right of [false,true])for(const bottom of [false,true]){
    t.stamp(0,0,cap,trim,right,bottom);
    if(raised)t.stamp(1,1,['.5565','5ab1.','5c1..','41...'],gemPalette(trim,garnet),right,bottom);
  }
  if(slot) {
    t.rect(5,1,n-10,1,steel[3]);
    t.rect(1,5,1,n-10,steel[3]);
  }
  return t;
}

// Thin, hooked branches occupy the corners only. No input rectangles are added.
export function thorn() {
  const t=new Tile(64);
  for(const vertical of [false,true]) {
    const line=(x,y,u,v,c,w=1)=>vertical?t.line(y,x,v,u,c,w):t.line(x,y,u,v,c,w);
    const stem=[[6,19],[13,9],[23,7],[30,11],[38,10],[44,7],[53,7],[61,3]];
    for(let i=1;i<stem.length;i++) {
      const [x,y]=stem[i-1],[u,v]=stem[i];
      line(x,y,u,v,steel[0],i>5?2:3);line(x+1,y,u+1,v,steel[i%2?2:3]);
      if(i<6) {
        line(u,v,u-4,v-5,steel[0],2);line(u,v,u-2,v-3,steel[4]);
        line(u+1,v+1,u+5,v+5,steel[0],2);line(u+1,v+1,u+4,v+4,steel[2]);
      }
    }
  }
  t.stamp(2,2,['....00000....','..003555300..','.01562222510.','.0530abca035.','0361acdeba163','0520bdffea025',
    '0420beffba024','0320aeeba0023','02310aba01322','.02510001520.','..015333510..','...0112110...','.....000.....'],gemPalette(steel,ruby));
  return t;
}


// Preserve hue-coded game information (mana, health, switch state, the
// character colour picker) while giving the remaining vector glyphs warm ink.
function ink(color) {
  if (!color) return color;
  const alpha=color.length===9?color.slice(1,3):'';
  const [r,g,b]=Buffer.from(color.slice(-6),'hex');
  const mix=(a,v)=>Math.max(0,Math.min(255,Math.round(a*.78+v*.22)));
  const rgb=[mix(r,Math.min(255,r*1.3+28)),mix(g,g*.78+6),mix(b,b*.79+12)];
  const light=.23*r+.58*g+.19*b;
  if(Math.max(r,g,b)-Math.min(r,g,b)<60 || b>r*1.3 && g<b) {
    const v=light<49?0:light<75?1:light<98?2:light<132?3:light<171?4:light<205?5:light<238?6:7;
    return '#'+alpha+(light<100||light>205?steel:trim)[v].slice(1);
  }
  return '#'+alpha+Buffer.from(rgb).toString('hex');
}

const fields=new Set(['WorldPreviewBorder','MinimapFrame','ChatPanel','EmoteHeader','EmotePanel','EmoteSlot']);
export function calamity(path,[size,viewport,ops]) {
  const k=path.split('/')[1];
  const make=tile=>[size,viewport,[tile.op()]];
  const recolor=paths=>paths.map(([op,d,fill,line,w])=>[op,d,ink(fill),ink(line),w]);
  if(k==='PhoneEditorSlot')return make(button());
  if(fields.has(k))return make(panel(Math.min(size[0]/2,32),k));
  if(k==='CharacterHue') return [size,viewport,ops];
  return [size,viewport,recolor(ops)];
}
