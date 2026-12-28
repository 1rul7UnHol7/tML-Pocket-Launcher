// Small action marks share one pixel pitch with the surrounding button.
// The spare edge belongs to the inset, it isn't a second outline or shadow.
import { Tile, ramp } from './pixel-tile.mjs';

export const GLYPH = 20;
export const FACE = 30;
const pc = {
  ink:'#19213a', silver:ramp('344865 6185a0 9dbeca c5e0df e4f2e2'),
  brass:ramp('69402f a55e30 cd8f41 e5b75b f7de93'),
  hide:ramp('4c2b30 774131 9e5434 c77c43 e5ab5d'),
  ice:ramp('213457 285e81 408da6 64b9c1 a1ddd9')
};
export const crimson = {
  ink:'#260e20', silver:ramp('543041 86606a b7958d e0c7ad f7e7c4'),
  brass:ramp('753333 a95a2a d88835 ecb650 ffdf83'),
  hide:ramp('411329 69192f 932439 b53b43 d86052'),
  ice:ramp('33213b 56415b 866280 b6929b e2c1af')
};
const liquids = {
  heal:ramp('60142e 9a1e3a c93444 ee5651 ff9a68'),
  mana:ramp('192f60 204e97 2875c8 44ace0 8de2e6'),
  buff:ramp('78332a b25624 d98927 f1b949 ffe594')
};

function flask(t,kind,p) {
  const {ink,brass:b,silver:s}=p;
  const [dark,deep,mid,lit,shine]=liquids[kind];
  const shades={x:ink,b:b[1],c:b[3],d:b[4],g:s[1],v:s[2],w:s[4],
                0:dark,1:deep,2:mid,3:lit,4:shine};
  // Short, round-bellied bottle. Keep the glass over the meniscus broken.
  if(kind==='heal') t.stamp(3,2,[
    '.....dccb.....',
    '....vggggg....',
    '.....vxxg.....',
    '....wvgxgg....',
    '..wwvgxxxggg..',
    '.wvg1111110gg.',
    '.vw344333210g.',
    'vw43222222110g',
    'vg32233322110g',
    'g032344321110g',
    'g01233321110gv',
    '.g0112211100g.',
    '..gg000000gg..',
    '....gggggg....'
  ],shades);
  // Pointed stopper and a teardrop foot for mana, broad shoulders for buffs.
  if(kind==='mana') t.stamp(4,2,[
    '.....43.....',
    '....4321....',
    '...vwwvgg...',
    '....vxxg....',
    '....vxxg....',
    '...wvxggg...',
    '..wv11110g..',
    '.w34433321g.',
    'vg322222210g',
    'vg224322110g',
    '.g13322110g.',
    '..g112110g..',
    '...g0110g...',
    '....vggg....',
    '.....gg.....'
  ],shades);
  if(kind==='buff') t.stamp(3,2,[
    '.....dccb.....','....vggggg....','.....vxxg.....','.....vxxg.....',
    '....wvgggg....','....vgxxxg....','...wg11110g...','..wv4433321g..',
    '..v432222210g.','.vg223332221g.','.v0234432110g.',
    'vg01233211100g','gb0001111000bg','.cbbbbbbbbbbc.'
  ],shades);
}

function satchel(t,p,red) {
  const {ink,hide:h,brass:b}=p;
  const colors={x:ink,0:h[0],1:h[1],2:h[2],3:h[3],4:h[4],g:b[2],h:b[4],a:b[1]};
  // The crimson bag is a pointed lockbox held by two hooked clasps.
  if(red) t.stamp(2,3,[
    '.....ggggaa.....','....ga....1a....','..134444333211..',
    '.g433333322222g.','.h322222222111g.','.g123222221110a.',
    '.a012333311100a.','gax00xxggxx000ag','hax111ghhg1110ag',
    'gax222xggx2210aa','a112221xx122110a','.g122211112110g.',
    '.agg111111110ga.','...aaaaaaaaaa...'
  ],colors);
  else t.stamp(2,3,[
    '.....433331.....','....31....11....','..344444333321..',
    '.43133333331221.','.3g122222221g21.','.2g111111111g11.',
    '12axxxxxxxx0a110','3121344443210121','2112xxghgxx10111',
    '211231xa12310111','1x12111111210x11','..100000000001..',
    '..111111111110..'
  ],colors);
}

function grapple(t,p,red) {
  const metal=red?p.brass:p.silver;
  t.stamp(2,2,[
    '........344332..','......344332221.','.....34321...321',
    '....3431.....321','...3431......321','..3431....4.3321',
    '..4321....44321.','.3431.....4321..','.332......3211..',
    '.321......21111.','.211............','..gggg..........',
    '.gh11ga.........','gh1..ga.........','ga..ag..........','.aggg...........'
  ],{...metal,g:p.brass[2],a:p.brass[0],h:p.brass[4]});
  if(red)t.stamp(2,7,['..3','.33','332'],metal);
}

function saddle(t,p,red) {
  t.stamp(2,3,[
    '............hhg.','.g..........ga..','.hg........3g...',
    '.g4332222233g1..','.g3333333332211.','g213222222211121',
    'a11g1111111g1011','..1agg222gga1..0','....11ggg11.....',
    '......a1a.......','......g.g.......','.....g...g......','.....gggga......'
  ],{...p.hide,g:p.brass[2],h:p.brass[4],a:p.brass[0]});
  if(red)t.stamp(7,9,['.g..g.','..gg..','..hh..','..gg..'],{g:p.brass[2],h:p.brass[4]});
}

function lens(t,kind,p) {
  const metal=p===crimson?p.brass:p.silver;
  t.line(11,11,15,15,p.hide[1],3);
  t.line(12,11,16,15,p.hide[3],1);
  t.line(14,17,17,14,metal[2]);
  t.stamp(2,2,[
    '....4332....','..44322221..','.43abxyy121.','.3abyyyyy21.',
    '32byyyyyyy21','32yyyyyyyy21','22yyyyyyyy21','21yyyyyyyy11',
    '.21yyyyyy11.','.121yyyy12..','..1122221...','....1111....'
  ],{...metal,x:pc.ice[3],y:pc.ice[1],b:pc.ice[2],a:pc.ice[4]});
  if(kind!=='search') t.rect(5,7,6,2,pc.silver[4]);
  if(kind==='zoomIn') t.rect(7,5,2,6,pc.silver[4]);
}

function cog(t,p) {
  const {silver:s,ink}=p;
  t.stamp(2,2,[
    '......4332......','......4332......','..43..3332..32..',
    '.4333.3332.3221.','..333311112322..','...321....122...',
    '43321......12221','43321......12221','33221......12211',
    '22221......12211','...221....122...','..222211112221..',
    '.3222.2221.2221.','..22..2221..21..','......2221......','......2111......'
  ],s);
  t.rect(7,7,6,6,ink);
  if(p===crimson)t.stamp(8,8,['.43.','4321','3211','.11.'],liquids.heal);
  else t.rect(8,8,4,4,p.ice[1]);
}

function jump(t,red) {
  const s=pc.silver;
  for(const y of [2,10]) {
    const span=red&&y===10?5:6;
    for(let i=0;i<=span;i++) {
      const rise=Math.floor((i+1)*.77);
      for(const x of [9-i,10+i]) {
        t.rect(x,y+rise,1,3,i===span?s[1]:s[2]);
        t.put(x,y+rise,i<3?s[4]:s[3]);
        t.put(x,y+rise+2,s[1]);
      }
    }
  }
}

function aim(t,kind,p) {
  const {silver:s,brass:b,ink}=p;
  const locked=kind==='locked';
  const m=locked?b:s;
  if(kind==='aim') {
    t.rect(9,3,2,14,s[3]);t.rect(3,9,14,2,s[3]);
    t.rect(9,3,1,6,s[4]);t.rect(3,9,6,1,s[4]);
    t.rect(10,11,1,6,s[1]);t.rect(11,10,6,1,s[1]);return;
  }
  for(let i=0;i<4;i++) {
    const point=(x,y,c)=>{
      for(let k=0;k<i;k++) [x,y]=[19-y,x];
      t.put(x,y,c);
    };
    if(kind==='manual'||kind==='smart') {
      for(let k=0;k<5;k++) {
        point(2+k,2,m[3]);point(2,2+k,m[2]);
        if(k<3){point(3+k,3,m[2]);point(3,3+k,m[1]);}
      }
    } else {
      for(let k=0;k<4;k++){
        point(9,2+k,m[3]);point(10,2+k,m[2]);
        point(6+k,4,m[2]);point(5+k,5,m[3]);point(4,6+k,m[2]);point(5,5+k,m[2]);
      }
    }
  }
  if(kind==='smart') {
    t.stamp(6,5,['4.........','43........','433.......','4333......','43333.....',
      '433333....','4333333...','43333222..','43323.....','432.33....','4...32....','.....2....'],b);
  } else if(locked){
    t.rect(7,8,6,5,liquids.heal[3]); t.rect(8,6,4,3,b[4]);
    t.rect(9,7,2,2,ink); t.rect(9,10,2,2,ink);
  } else t.rect(9,9,2,2,kind==='manual'?s[2]:b[4]);
}

function chat(t,p) {
  t.stamp(2,3,[
    '...4444433333...','.44443333333332.','4333333333333322',
    '4333333333333322','333xx33xx33xx322','333xx33xx33xx322',
    '3333333333333322','2333333333333322','.22233333332221.',
    '...3222222221...','...3221.........','...221..........','...1............'
  ],{...pc.silver,x:p.ink});
}

function map(t,marker,p) {
  if(marker) {
    t.stamp(4,2,[
      '...gggggg...','..hg43220g..','.hg4322220g.','hg432xx2210g',
      'g432x..x210g','g432x..x210g','g3222xx2110g','a2222222110a',
      '.a12222210a.','..a122210a..','...a1210a...','....g10a....','.....ga.....','.....aa.....'
    ],{...liquids.heal,g:p.brass[2],h:p.brass[4],a:p.brass[0],x:p.ink});
  } else {
    t.stamp(2,3,[
      '...44.....33....','.44443..332233..','4444433322223333',
      '4ww4433222223332','4wwww3222xx2xx32','4444w32222xxx332',
      '4433wbb2222x2332','443333wb22xxx332','4333332wbxx2xx32',
      '43333322bb223332','4333332222223332','3333332222223322',
      '322..32222..2222','......222....222'
    ],{...p.brass,w:'#709873',b:p.ice[2],x:liquids.heal[1]});
  }
}

function compass(t,kind,p) {
  const m=p.silver;
  for(let i=0;i<4;i++) for(let y=0;y<5;y++){
    const w=kind==='move'?Math.min(3,y):[0,1,1,1,0][y];
    for(let k=-w;k<=w+1;k++){
      let x=9+k,v=1+y;
      for(let j=0;j<i;j++) [x,v]=[19-v,x];
      t.put(x,v,m[y===4?1:k<0?4:2]);
    }
  }
  t.rect(8,8,4,4,p.brass[1]);t.rect(9,8,2,3,p.brass[3]);t.put(9,8,p.brass[4]);
  if(kind==='move'){t.rect(7,5,6,1,p.ink);t.rect(7,14,6,1,p.ink);}
}

function helm(t,p) {
  t.stamp(1,1,[
    '.......4332.......','.....44333221.....','....4333gg2221....',
    'g..4333ghhg2221..g','gg.43333gg22221.gg','ahgg3211111122ggga',
    '.ag31xxxxxxxx12ga.','..a3xxrrxxxxrr2a..','..43xxxrrxxrrx21..',
    '..32x2xxxxxx2x21..','..32x32211221x21..','.321..322221..211.',
    '.1gg...2111...gg1.','..ahggxxggxxggga..','....aggaffagga....',
    '......agrra.......','........aa........'
  ],{...p.silver,x:p.ink,r:liquids.heal[3],f:liquids.heal[4],g:p.brass[2],a:p.brass[0],h:p.brass[4]});
}

// Shared shapes use the interface palette only in the inventory and editor.
const menu = {
  ink:'#1d1d40', silver:ramp('303069 515193 7c8ccd bbd7eb e3e8f2'),
  brass:ramp('3a341a 856600 e9b000 f4d957 fbf28e'),
  hide:ramp('2e0d1d 42281d 573b26 875737 bc8956'),
  ice:ramp('303069 47539c 7285cf 9dc4e3 def5fd')
};

export function menuGlyph(kind,themed) {
  return drawGlyph(kind,themed,themed?crimson:menu);
}

export function icon(kind,themed=false) {
  return drawGlyph(kind,themed,themed?crimson:pc);
}

function drawGlyph(kind,themed,p) {
  const t=new Tile(GLYPH);
  switch(kind) {
    case 'heal':case 'mana':case 'buff':flask(t,kind,p);break;
    case 'bag':satchel(t,p,themed);break;
    case 'hook':grapple(t,p,themed);break;
    case 'mount':saddle(t,p,themed);break;
    case 'gear':cog(t,p);break;
    case 'zoomIn':case 'zoomOut':case 'search':lens(t,kind,p);break;
    case 'manual':case 'aim':case 'target':case 'locked':case 'smart':aim(t,kind,p);break;
    case 'jump':jump(t,themed);break;
    case 'chat':chat(t,p);break;
    case 'map':case 'pin':map(t,kind==='pin',p);break;
    case 'move':case 'stickAim':compass(t,kind,p);break;
    case 'helm':helm(t,p);break;
    default:uiSymbol(t,kind,p);
  }
  // The 1px contour follows cut-ins. It uses the same shadow as the rim.
  return t.outline(p.ink,1);
}

function uiSymbol(t,kind,p) {
  const {ink,silver:s,brass:b,ice:i}=p;
  const stamp=(x,y,rows,colors={...s,x:ink,g:b[2],h:b[4],b:b[0]})=>t.stamp(x,y,rows,colors);
  switch(kind) {
    case 'aimUse':
      // A forward-pointing tip distinguishes aim-and-fire from target lock.
      stamp(2,2,[
        '.........4444333','.........4333332','..........333332','...........33332',
        '..........433332','.........432.332','........432...32','.......432.....2',
        '...g..432.......','...hg432........','...ghg2.........','....ggg.........',
        '...22.gg........','..22............','.gg.............','gg..............'
      ]);break;
    case 'dash':case 'dashLeft':
      for(const x of [3,10]) for(let y=0;y<14;y++){
        const off=Math.round(Math.min(y,13-y)*.75);
        t.rect(x+off,y+3,3,1,y<7?s[3]:s[2]);
        t.put(x+off,y+3,y<7?s[4]:s[1]);
      }
      if(kind==='dashLeft')t.p.reverse();break;
    case 'pointer':
      stamp(4,2,['4','43','433','4333','43333','433333','4333333',
        '43333332','432233332','4322222222','432232','432.32','42..332','.....32','.....22']);
      break;
    case 'swap':case 'sort':
      for(let k=0;k<2;k++){
        const m=k===1?s:b;
        for(let u=0;u<14;u++) {
          const wing=u<5?Math.min(3,u):1;
          for(let a=-wing;a<=wing;a++){
            let x=6+a,y=u+3;
            if(k){x=19-x;y=19-y;}
            if(kind==='swap')[x,y]=[19-y,x];
            t.put(x,y,m[u===4||a===1&&u>4?1:a<0?4:2]);
          }
        }
      }
      break;
    case 'trash':
      t.rect(5,7,10,9,s[1]);t.rect(5,7,8,8,s[2]);
      t.rect(7,2,6,3,s[2]);t.rect(9,3,2,2,ink);
      t.rect(3,5,14,2,s[3]);t.rect(4,5,7,1,s[4]);
      t.rect(5,7,10,1,s[0]);for(const x of [7,10,13])t.rect(x,9,1,5,s[0]);
      break;
    case 'star':
      stamp(2,2,[
        '.......44.......','.......43.......','......4433......','......4333......',
        '.....443332.....','4444444333222222','.43333333322221.','..433333322221..',
        '...4333322221...','....33332221....','...2333322221...','...2332222221...',
        '...3322111221...','..3321....1121..','..31........11..'
      ],b);break;
    case 'ruler':
      t.rect(2,6,16,8,b[1]);t.rect(2,6,16,6,b[3]);t.rect(3,6,13,1,b[4]);
      for(let k=0;k<5;k++)t.rect(4+k*3,6,1,k%2?2:4,b[0]);
      break;
    case 'stack':
      for(const [x,y] of [[2,8],[11,5]]) {
        t.rect(x,y,7,7,b[1]);t.rect(x,y,6,6,b[2]);t.rect(x,y,6,1,b[4]);
        t.rect(x,y+2,7,1,ink);t.rect(x+2,y+2,2,2,b[4]);
      }
      stamp(3,2,['....3','..3333','.33.3','33...'],s);
      stamp(10,14,['....33','.3.33','3333','.3..'],s);break;
    case 'pvp':
      stamp(4,2,['.....43.....','....4321....','....4321....','....4321....',
        '....4321....','....4321....','....4321....','....4321....','g...4321...g',
        'hgg.4321.ggg','.bggghhgggb.','...bbggbb...','.....gb.....','.....gb.....','....hggb....']);break;
    case 'hand':
      stamp(3,2,['....43........','...4321.......','...4321.......','...4321.......',
        '...4321.......','...432133.....','...432132132..','43.43213213212',
        '34343323323322','.3333333333322','..333333333322','...3333333321.',
        '....32222221..','....gggggggg..','....hhhggggg..']);break;
    case 'keyboard':
      t.rect(2,5,16,10,s[1]);t.rect(2,5,15,9,s[0]);
      for(let y=0;y<2;y++)for(let x=0;x<5;x++) t.rect(3+x*3,6+y*3,2,2,s[y===0?3:2]);
      t.rect(6,12,8,1,s[4]);break;
    case 'performance':
      for(let j=0;j<3;j++){
        const h=[5,9,13][j],mat=j===2?b:s;
        t.rect(3+5*j,16-h,3,h,mat[2]);t.rect(3+5*j,16-h,3,2,mat[4]);
      }
      t.rect(2,16,16,1,s[1]);break;
    case 'sliders':
      for(let [j,x] of [6,13,8].entries()) {
        let y=4+j*5;t.rect(2,y,16,2,s[1]);t.rect(2,y,16,1,s[3]);
        t.rect(x-2,y-1,5,4,b[0]);t.rect(x-2,y-1,4,3,b[2]);t.rect(x-1,y-1,2,1,b[4]);
      }break;
    case 'layout':case 'view':
      t.rect(2,4,16,12,s[0]);t.rect(2,4,16,1,s[3]);t.rect(2,4,1,11,s[2]);
      t.rect(3,5,14,10,i[0]);
      if(kind==='layout'){
        t.rect(4,6,12,2,b[3]);t.rect(4,9,3,5,i[2]);
        t.rect(8,9,8,2,s[3]);t.rect(8,12,8,2,s[1]);
      }else{
        t.rect(3,5,14,10,'#427094');t.rect(12,6,3,3,b[3]);
        t.face('#203258',3,13,8,7,12,12,14,10,16,12,16,14,3,14);
        t.face(s[3],6,10,8,7,10,10,8,9);
        t.face('#589074',3,13,6,12,11,14,16,11,16,15,3,15);
      }break;
    case 'sound':
      stamp(2,3,[
        '.......h.....3..','......hh......3.','.....hhg..3...32','....hhgg...3...2',
        '433ghggg....2..2','433ghggg....2..2','333ggggg....2..2','333ggggg....2..2',
        '222ggggb...2...2','....gggb..2...21','.....ggb......2.','......gb.....2..','.......b........'
      ]);break;
    case 'controls':
      stamp(2,5,[
        '..444433333332..','.43333333333222.','.33x3333333gx22.',
        '.3xxx33333gxg22.','233x3333333g2221','2333333333332221',
        '2333322222222221','23321......12221','2321........1221','.21..........11.'
      ]);break;
    case 'potions':
      for(const [x,y,kind] of [[7,2,'heal'],[3,10,'buff'],[11,10,'mana']]){
        stamp(x,y,['.3443.','..11..','.2332.','343322','432211','321110','.1100.'],liquids[kind]);
      }break;
    case 'zooms':
      for(const [x,y] of [[9,2],[2,9]]){
        t.oval(x+3,y+3,3,3,s[2]);t.oval(x+3,y+3,2,2,i[0]);t.line(x+5,y+5,x+7,y+7,b[2],2);
        t.rect(x+2,y+3,3,1,s[4]);if(y===2)t.rect(x+3,y+2,1,3,s[4]);
      }break;
    default:throw Error('Unknown touch symbol '+kind);
  }
}
