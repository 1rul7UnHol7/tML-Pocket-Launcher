import { Tile, ramp } from './pixel-tile.mjs';

// The dial is independent of the binding count. Only the selected slice
// varies in width. All parts are drawn at the same final pixel pitch.
const brass = ramp('110e1b 371c28 71332b a55632 d88741 f5b957 ffde87 fff3bd');
const wine = ramp('170c1b 2a1022 401526 57192b 782331 a6373a d0624b');
const fire = ramp('230d1b 480d25 86142a bb1a31 e73337 ff6c42 ffad57 fff2aa');

function pcDisc(size, radius) {
  const t=new Tile(size), c=(size-1)/2;
  for(let y=0;y<size;y++) for(let x=0;x<size;x++) {
    const d=Math.hypot(x-c,y-c);
    if(d>radius)continue;
    t.put(x,y,d>radius-1?'#ed15243a':d>radius-2?'#b18caec4':'#d324354e');
  }
  return t;
}

function pcDirections() {
  const t=new Tile(20);
  for(const [x,y] of [[8,1],[15,8],[8,15],[1,8]])
    t.stamp(x,y,['.00.','0000','0000','.00.'],['#d6eaf6']);
  return t;
}

function medallion(t, m, g) {
  const c=t.n/2;
  for(let y=0;y<t.n;y++) for(let x=0;x<t.n;x++) {
    const u=x+.5-c, v=y+.5-c, d=Math.hypot(u,v);
    if(d>c-.1)continue;
    const lit=u+v < -c*.42, edge=Math.floor(c-d);
    const metal=lit ? (u+v < -c*1.24 ? 6 : 5) : u+v>c*.8 ? 2 : 3;
    let ink=m[2];
    if(edge===0)ink=brass[0];
    else if(edge===1)ink=brass[metal];
    else if(edge===2)ink=brass[lit?3:1];
    else if(edge===3)ink=m[0];
    else if(d>c-6)ink=m[lit?2:4];
    else if(u+v<-c*.44)ink=m[3];
    if(edge===1 && Math.min(Math.abs(u),Math.abs(v))<c*.15)ink=brass[1];
    if(edge===4 && Math.abs(Math.abs(u)-Math.abs(v))<2)ink=g[lit?5:3];
    t.put(x,y,ink);
  }
}

// Four split prongs cradle a concave star. The highlight is deliberately
// off-centre; the bottom facet and the claws stay dark against a light map.
export function radialGlyph(red) {
  if(!red)return pcDirections();
  const g=fire, t=new Tile(20);
  const palette={...brass,a:g[1],b:g[2],c:g[3],d:g[4],e:g[5],f:g[6],w:g[7]};
  t.stamp(0,0,[
    '.........00.........',
    '........0670........',
    '.......053240.......',
    '...00..00ee00..00...',
    '...060..0fd0..040...',
    '....0500efdc0040....',
    '.....00bfwecb00.....',
    '..00..bfwweca..00...',
    '.05.00efwfeda00.040.',
    '063efffwwfeeddcca240',
    '072deeeffeeedcbba230',
    '.04.00cdeedcb00.030.',
    '..00..acdedba..00...',
    '.....00aceda000.....',
    '....0400bdda0030....',
    '...030..0cd0..020...',
    '...00..00bc00..00...',
    '.......042230.......',
    '........0340........',
    '.........00.........'
  ],palette);
  return t;
}

export function radialHub(red) {
  const t=red?new Tile(30):pcDisc(30,14.9);
  if(red)medallion(t,wine,fire);
  const gem=radialGlyph(red);
  gem.p.forEach((color,i)=>{if(color!=='#00000000')t.put(5+i%20,5+Math.floor(i/20),color);});
  return t;
}

export function radialDial(red) {
  if(!red)return pcDisc(96,46);
  const t=new Tile(96), m=wine, g=fire;
  for(let y=0;y<96;y++) for(let x=0;x<96;x++) {
    const u=x-47.5,v=y-47.5,d=Math.hypot(u,v);
    if(d>45.9)continue;
    const light=(u+v)/46, a=Math.min(Math.abs(u),Math.abs(v));
    const lip=light< -1.24?6:light<-.5?5:light<.6?4:light<1.2?3:2;
    const cut=Math.abs(Math.abs(u)-Math.abs(v));
    let ink=m[light<-.64?3:2];
    if(d>44.7)ink=brass[0];
    else if(d>43.5)ink=brass[lip];
    else if(d>42.4)ink=brass[light<-.5?3:1];
    else if(d>41.3)ink=m[0];
    else if(d>39.6)ink=m[light<-.5?2:4];
    else if(d<16.6)ink=brass[0];
    else if(d<17.8)ink=brass[light<0?3:2];
    else if(d<19)ink=m[0];
    else if(d<21)ink=m[light>0?1:3];
    // Split the metal rail into four clasps and short enamel inlays.
    if(d>42.5 && d<44.6 && cut<4)ink=brass[1];
    if(d>40.2 && d<41.3 && a>6 && a<16)ink=g[light<0?4:3];
    if(d>38.6 && d<40 && cut<6)ink=m[4];
    t.put(x,y,ink);
  }
  const p={...brass,a:g[2],b:g[4],c:g[6]};
  for(let i=0;i<4;i++) {
    const top=['......00......','.....0660.....','...00565300...',
               '00054211345000','05210aab012340','010.0bc30..010','.....0100.....'];
    const corner=['.....0000','....05430','...063100','..06310..',
                  '.05310...','05310....','0410.....','030......','00.......'];
    for(const [x0,y0,rows] of [[41,0,top],[13,13,corner]]) {
      rows.forEach((row,y)=>[...row].forEach((ch,x)=>{
        if(ch==='.')return;
        let u=x+x0,v=y+y0;
        for(let j=0;j<i;j++) [u,v]=[95-v,u];
        t.put(u,v,p[ch]);
      }));
    }
  }
  return t;
}

// Crop to the top sector's bounding square instead of storing nine full
// transparent dials. The pivot is (32,48), shared with RadialArtwork.
export function radialFocus(red,count,g=fire,rail=brass) {
  const t=new Tile(64);
  for(let y=0;y<48;y++)for(let x=0;x<64;x++) {
    const u=Math.abs(x-31.5),v=47.5-y,d=Math.hypot(u,v);
    const edge=(Math.PI/count-Math.atan2(u,v))*d;
    if(!red) {
      if(d>=15 && d<=45 && edge>=.85)t.put(x,y,d>42?'#ffdf80':'#de40789a');
      continue;
    }
    if(d<18 || d>44.9 || edge<.85) continue;
    const shade=d>37?4:d>29?3:2;
    let ink=g[shade];
    if(d>42)ink=rail[d>44?2:d>43?6:4];
    else if(d>40.3)ink=g[6];
    else if(d<19.2 || edge<1.8)ink=g[4];
    else if(d<21 || edge<2.8)ink=g[1];
    t.put(x,y,ink);
  }
  if(red)t.stamp(25,0,[
    '.....0000.....','....067760....','...06566540...','..0542112340..',
    '.04310ff01330.','031.0fwfe0.120','00...0ec0...00','......00......'
  ],{...rail,w:g[7],f:g[6],e:g[5],c:g[3]});
  return t;
}

export function radialDivider(red) {
  const t=new Tile(28), m=wine;
  if(!red) {
    t.rect(13,0,2,27,'#628caec4');
    return t;
  }
  t.rect(13,1,2,26,m[0]);
  t.rect(14,4,1,18,m[4]);
  t.stamp(11,0,['.0000.','054320','.0310.','..00..'],brass);
  t.stamp(11,23,['..00..','.0320.','042210','.0000.'],brass);
  return t;
}
