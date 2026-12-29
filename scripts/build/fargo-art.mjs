// Fargo uses a midnight field, prismatic enamel and a white soul crest.
// Retain the shared texture coordinates, including the inventory sheet and
// the stretch bands in menu panels. These recipes affect artwork only.
import { Tile, ramp, clear } from './pixel-tile.mjs';
import { crimson, icon } from './touch-glyphs.mjs';
import { radialFocus } from './radial-art.mjs';

const violet = ramp('07061a 0d0c29 16143b 312669 5a3d9d 9055e4 c390ff f2deff');
const mint = ramp('041a2c 082f45 075067 008b94 00c9aa 00ffc5 8affea efffff');
const blue = ramp('050d2b 0e2052 153983 1359bb 008df5 23cfff 94faff f0ffff');
const orchid = ramp('250d36 48144f 7e237e b633af f441ca ff74e4 ffb6fc fff5ff');
const amber = ramp('250f27 522038 963824 c86b16 ff9e14 ffd42e fff694 fffff1');
const pearl = ramp('080d24 1a1b4a 403975 6863ae a6a4ea cad4ff e6f8ff ffffff');
const focus = ramp('110e2a 291549 64268f 9d36b0 eb50c5 ff9af7 ffe45d fffff0');

// Clockwise from the right. Keep each facet a single hue on the pixel grid.
const spectrum = [violet,orchid,blue,orchid,amber,amber,mint,blue];
function enamel(x,y) {
  return spectrum[(Math.round(Math.atan2(y,x)*4/Math.PI)+8)%8];
}

// Preserve each shade of the shared glyphs, especially fine metal edges.
const metals = new Map([[crimson.ink,violet[0]]]);
for(const [source,colors] of [[crimson.silver,pearl],[crimson.brass,amber],
    [crimson.hide,violet],[crimson.ice,blue]]) {
  source.forEach((color,i)=>metals.set(color,colors[i+(source===crimson.hide?2:3)]));
}

// Give linework and highlights separate ramps. Preserve opacity, the actual
// colour selector and the colours that identify potions, health and mana.
function ink(color, semantic) {
  if (!color || color === clear) return color;
  if (metals.has(color)) return metals.get(color);
  const [r,g,b] = Buffer.from(color.slice(-6),'hex');
  if (semantic && Math.max(r,g,b)-Math.min(r,g,b)>55) return color;
  const value = .30*r + .55*g + .15*b;
  const index = [34,58,82,112,145,178,218].filter(v => value>=v).length;
  const palette = r>g+16 && g>b+10 ? amber : r>g+22 ? orchid : pearl;
  return color.slice(0,-6) + palette[index].slice(1);
}

function crystal(t,x,y,r,colors=mint) {
  for(let j=-r;j<=r;j++) for(let i=-r;i<=r;i++) {
    const edge=Math.abs(i)+Math.abs(j);
    if(edge>r) continue;
    const shade=edge===r?0:i===0&&j<=0?7:i<0?(j<=0?6:4):(j<0?5:3);
    t.put(x+i,y+j,colors[shade]);
  }
}

function star(t,x,y,p=mint) {
  t.rect(x-1,y,3,1,p[4]);
  t.rect(x,y-2,1,5,p[5]);
  t.put(x,y,p[7]);
}

// White facets surround a dark face and a four-pointed spectral flame.
function soul() {
  const t=new Tile(20);
  for(const flip of [false,true]) {
    t.stamp(0,0,[
      '..0......0','..50....04','..450..047','..37500456','...3650453',
      '.0.0243400','.50..020..','0470......','.3750.....','..350.....',
      '...20.....','..30......','.450......','04750.....','.03450....',
      '...024550.','.....02354','.......034','........02'
    ],flip?orchid:mint,flip);
    t.stamp(0,0,[
      '..........','..........','........00','......0077','.....07777',
      '....077777','...0777765','...0766500','...06650..','...0650...',
      '...0550...','...0440...','...0450...','....0340..','....023400',
      '.....02334','......0023','........00'
    ],flip?pearl:[...pearl.slice(0,5),pearl[6],pearl[7],pearl[7]],flip);
  }
  t.rect(7,9,6,5,violet[0]);
  t.stamp(6,7,['...ab...','...ab...','..dabf..','dce77gfh','..c77g..','...eb...','...eb...','...eb...'],
    {...pearl,a:mint[5],b:blue[6],c:mint[6],d:mint[4],e:blue[5],f:amber[5],g:orchid[6],h:orchid[4]});
  t.stamp(4,16,['.350....053.','..57544575..','...036630...','.....00.....'],orchid);
  star(t,16,10,amber);
  return t;
}

function mark(t,glyph) {
  const offset=(t.n-glyph.n)/2;
  glyph.p.forEach((color,i)=>{
    if(color!==clear) t.put(offset+i%glyph.n,offset+Math.floor(i/glyph.n),color);
  });
  return t;
}

function button(pressed) {
  const t=new Tile(30);
  const p=pressed?blue:violet;
  t.box(1,6,violet[0]);
  t.box(2,5,p[4]);
  t.box(3,5,p[1]);
  t.box(4,4,p[3]);
  t.box(5,3,p[2]);
  for(let j=6;j<24;j++) {
    for(const side of [2,27]) {
      const c=enamel(side-14.5,j-14.5);
      t.put(side,j,c[pressed?7:5]);
      t.put(side===2?1:28,j,c[3]);
      t.put(j,side,enamel(j-14.5,side-14.5)[pressed?7:5]);
    }
  }
  for(const flip of [false,true])for(const bottom of [false,true]) {
    const edge=bottom?(flip?orchid:amber):(flip?violet:mint);
    const gem=bottom?(flip?orchid:blue):(flip?blue:mint);
    t.stamp(0,0,['.......00','....00453','...046420','..057300.','.04520...','.0320....','.030.....','.02......'],edge,flip,bottom);
    t.stamp(9,0,['...000','000565','243476','..0234','....02'],pressed?amber:gem,flip,bottom);
    if(flip===bottom)star(t,flip?25:4,bottom?25:4,edge);
  }
  return t;
}

// The dial, stick and knob share a beveled rail. Leave the centre of the
// editor and selection rings transparent for the artwork underneath.
function disc(n,ring=false) {
  const t=new Tile(n),r=n/2;
  for(let y=0;y<n;y++) for(let x=0;x<n;x++) {
    const u=x+.5-r,v=y+.5-r,d=Math.hypot(u,v);
    const b=Math.floor(r-d-(n===96?2:0));
    if(b<0 || ring&&b>4)continue;
    const theta=Math.atan2(v,u),light=u+v<0;
    const facet=Math.cos(8*theta),hue=enamel(u,v);
    let c=violet[2];
    if(b===0)c=violet[0];
    else if(b===1)c=hue[facet>.8?7:light?5:4];
    else if(b===2)c=hue[3];
    else if(b===3)c=hue[light?4:3];
    else if(b===4)c=violet[1];
    else if(b<8)c=facet>.4?hue[2]:violet[3];
    if(n===96 && d<20)c=d<17?violet[1]:d<18?hue[5]:violet[0];
    t.put(x,y,c);
  }
  if(n>=60) {
    for(let i=0;i<8;i++) {
      const a=i*Math.PI/4, radius=r-(n===96?6:4);
      crystal(t,Math.round(r-.5+radius*Math.cos(a)),Math.round(r-.5+radius*Math.sin(a)),n===96?4:3,spectrum[i]);
      const b=a+Math.PI/8;
      star(t,Math.round(r-.5+(radius-3)*Math.cos(b)),Math.round(r-.5+(radius-3)*Math.sin(b)),spectrum[(i+1)%8]);
    }
  }
  return t;
}

function corner() {
  const t=new Tile(64);
  for(const vertical of [false,true]) {
    const link=(x,y,u,v,c,w=1)=>vertical?t.line(y,x,v,u,c,w):t.line(x,y,u,v,c,w);
    for(const [x,y,u,v] of [[10,12,20,5],[20,5,33,5],[33,5,39,10],[39,10,50,10],[50,10,61,2],
        [12,16,25,10],[25,10,36,14],[36,14,46,14]]) {
      link(x-1,y-1,u-1,v-1,violet[0],4);
      const hue=vertical?(x>30?orchid:amber):(x>30?blue:mint);
      link(x,y,u,v,hue[3],2);
      link(x,y,u,v,hue[5]);
    }
    for(const [x,y] of [[26,6],[45,11]])crystal(t,vertical?y:x,vertical?x:y,4,vertical?amber:orchid);
    star(t,vertical?4:53,vertical?53:4);
    star(t,vertical?16:30,vertical?30:16,orchid);
  }
  crystal(t,11,11,11,violet);
  crystal(t,11,11,8,amber);
  crystal(t,11,11,5,blue);
  star(t,11,11);
  return t;
}

const slotFields={
  SlotGreen:'#1e4547',SlotTeal:'#193859',SlotPink:'#622d5d',SlotPurple:'#472b78',
  SlotShop:'#493453',SlotNew:'#1d5261',SlotFavorite:'#553873',SlotOccupied:'#302355',
  Tool:'#382966',EditorActionGreen:'#175465',EditorActionTeal:'#223c65',EditorActionUnbound:'#532548'
};

function frame(n,key) {
  const t=new Tile(n);
  const open=/^(MinimapFrame|WorldPreviewBorder|ToolOutline)$/.test(key);
  const selected=/Selected$|Pressed$|SwitchOn|ToggleOn|ToolOutline/.test(key);
  const title=/Title$|Header$/.test(key);
  const recessed=/Row$|Panel$|Popup$|Stat$|Frame$/.test(key);
  const on=key==='SwitchOn'||key==='ToggleOn';
  const rim=key==='ToggleOff'?orchid:on?mint:selected?amber:title?blue:violet;
  const fill=slotFields[key]??(key==='ToggleOff'?orchid[1]:on?mint[2]:selected?blue[2]:recessed?violet[1]:violet[2]);
  t.box(0,4,violet[0]);
  t.box(1,3,rim[selected||title?5:4]);
  t.box(2,2,rim[2]);
  t.box(3,1,open?clear:fill);
  if(!open) {
    t.rect(5,3,n-10,1,recessed?violet[0]:rim[3]);
    t.rect(5,n-4,n-10,1,recessed?violet[2]:rim[1]);
  }
  for(const right of [false,true])for(const bottom of [false,true]) {
    const hue=right?(bottom?orchid:violet):(bottom?amber:mint);
    t.stamp(0,0,['...000','..0453','.05620','0450..','032...','010...'],selected?pearl:hue,right,bottom);
    if(title) t.stamp(2,2,['...654','..420.','.430..','620...','50....'],hue,right,bottom);
  }
  if(key.startsWith('SlotFavorite')) {
    t.stamp(4,0,['0000000','0544450','0433340','0435340','0430340','040.040','00...00'],orchid);
  }
  if(key==='SlotNew')star(t,n-6,4,amber);
  if(key==='TabSelected')crystal(t,n/2,3,3);
  if(selected) t.rect(5,n-2,n-10,1,rim[6]);
  return t;
}

function glyph(kind) {
  const t=icon(kind,true);
  if(kind==='jump') {
    // Let each chevron catch a different side of the spectrum.
    t.p=t.p.map((c,i)=>{
      if(c===clear||c===crimson.ink)return c===clear?clear:violet[0];
      const x=i%t.n,top=i<10*t.n;
      const hue=top?(x<10?mint:blue):(x<10?orchid:violet);
      return hue[pearl.indexOf(ink(c,false))>=5?7:5];
    });
    return t;
  }
  const semantic=['heal','mana','buff','potions'].includes(kind);
  t.p=t.p.map(c=>ink(c,semantic));
  return t;
}

function artwork(group,key,width,height,action) {
  if(group==='MobileControls') {
    if(key==='PhoneRadialGlyph')return soul();
    if(['PhoneJumpGlyph','MoveJumpHint','MoveJumpHintOriginal'].includes(key))return glyph('jump');
    if(key==='JoystickKnob')return mark(disc(30),soul());
    if(key==='AttackAimOnly')return mark(disc(30),glyph('stickAim'));
    if(key==='AttackAimUse'||key==='JoystickKnobBaseOriginal')return disc(30);
    if(width===30) {
      const plate=button(/Pressed|Yellow|Locked|TargetLockOn/.test(key));
      return action?mark(plate,glyph(action)):plate;
    }
    if(width===60)return disc(60);
  }
  if(group==='MobileMenu'&&key==='EditorJumpGlyph')return glyph('jump');
  if(group==='MobileHud') {
    if(key==='Thorn')return corner();
    if(key.startsWith('Toolbar'))return button(key==='ToolbarSelected');
  }
  if(group==='Radial') {
    if(key==='Dial')return disc(96);
    if(key==='Hub')return mark(disc(30),soul());
    if(key.startsWith('Focus'))return radialFocus(true,Number(key.slice(5)),focus,blue);
  }
  if(width===46)return disc(width,true);
  if(width===height && [18,26,32].includes(width))return frame(width,key);
  return null;
}

// Retain action silhouettes, sheet coordinates and sector masks from the
// common artwork. Never adjust targeting or layout to accommodate a theme.
export function fargo(path,[size,viewport,ops],action) {
  const [group,key]=path.split('/');
  if(key==='CharacterHue')return [size,viewport,ops];
  const semantic=group==='Items'||/^(Heart|Mana|RadialBuff|MobileDelete|QuickPotions|WorldPreview.*|WorldDifficulty.*)$/.test(key);
  const paint=c=>ink(c,semantic);
  const layers=ops.map(([op,a,b,c,d])=>{
    if(op==='svgPath')return [op,a,paint(b),paint(c),d];
    if(op!=='pixels')throw Error('Unknown drawing operation: '+op);
    const tile=artwork(group,key,a,b,action);
    return tile?tile.op():[op,a,b,c.map(paint),d];
  });
  return [size,viewport,layers];
}
