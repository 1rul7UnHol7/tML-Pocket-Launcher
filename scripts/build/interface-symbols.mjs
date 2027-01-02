// Symbols for selection cards, the bag and the in-game control editor.
// The same 20 unit inset as the action buttons, with room for a one-unit keyline.
import { Tile, clear, ramp } from './pixel-tile.mjs';
import { menuGlyph } from './touch-glyphs.mjs';

const bronze=ramp('260f20 5c2630 96442e c97a31 f1b54b ffe39a');
const mist=ramp('221629 493248 77556a af8584 e0baa1 fce4bd');
const tide=ramp('152442 164d65 197e8a 29aea7 60dcbe c6f5d5');
const fire=ramp('290e20 6d172d a52032 d03b3c f3654c ffb776');
const sky=ramp('121e42 253872 33569d 4b8bd2 73c7e1 c1f7ef');
const moss=ramp('182333 234538 34724e 52a564 8fd270 daed95');
const blue=ramp('1d1d40 303069 515193 7c8ccd bbd7eb e3e8f2');
const accent=ramp('1d1d40 303069 47539c 7285cf 9dc4e3 def5fd');
const steel=ramp('24242c 47475e 6e6d85 a1a1ba d4d4e6 f5f5ff');
const editor=ramp('2d1f42 303069 7285cf 78a6d7 b8d4e8 e3e8f2');
const keycap=ramp('161625 454553 787888 b7b7c2 e3e3ec ffffff');
const green=ramp('1d1d40 0c301d 328c41 60d34e 86ed61 b2f18c');
const red=ramp('390003 660f14 a31920 e2000b ff555d ffb7ae');
const metals={
  plate:steel,helmet:steel,boots:steel,tools:steel,cart:steel,anvil:steel,shield:steel,
  copy:editor,undo:editor,redo:editor,touchpad:editor,joystick:editor,wheel:editor,
  back:red,key:keycap
};
const jewels={shirt:steel,shield:steel,kit:red};

const menuSymbols={
  MobilePlay:'play',PauseResume:'play',MobileAdd:'plus',MobileRename:'quill',WorldName:'quill',
  Back:'back',WorldSeed:'seed',WorldDropdown:'down',Heart:'heart',Mana:'manaStar',
  EditorSimple:'sprout',EditorAdvanced:'crown',EditorCustom:'tools',EditorMultitouch:'touchpad',
  EditorPlainButton:'key',EditorJoystick:'joystick',EditorRadial:'wheel',EditorMove:'move',
  EditorCopy:'copy',EditorUndo:'undo',EditorRedo:'redo',EditorApply:'accept',EditorDiscard:'cancel',
  EditorUnbound:'unbound',EditorYellowCircle:'keyGold',PlayerSliderKnob:'knob',
  MobileDelete:'trash',MobileFavorite:'star',EditorGear:'gear',EditorAimCross:'aim',
  EditorJumpGlyph:'jump',EditorMountGlyph:'mount',EditorGrappleGlyph:'hook'
};
const inventorySymbols={
  Bag:'bag',BlockSwapOff:'swapOff',BlockSwapOn:'swapOn',Craft:'tools',CraftEmpty:'anvil',
  Defense:'shield',DefenseComplete:'shield',Deposit:'deposit',DepositAll:'depositAll',
  EmptyAccessory:'ring',EmptyAmmo:'ammo',EmptyBody:'plate',EmptyCoin:'coin',EmptyDye:'dye',
  EmptyGrapple:'hook',EmptyHead:'helmet',EmptyLegs:'boots',EmptyLightPet:'wisp',EmptyMinecart:'cart',
  EmptyMount:'mount',EmptyPet:'paw',EmptyVanityAccessory:'pendant',EmptyVanityBody:'shirt',
  EmptyVanityHead:'hat',EmptyVanityLegs:'trousers',Equipment:'plate',Favorite:'star',Grid:'grid',
  House:'house',InventorySort:'kit',Link:'link',Loadout:'shirt',Loot:'loot',LootAll:'lootAll',
  Pvp:'pvp',QuickStack:'stack',QuickStackCurrent:'chest',QuickStackNearby:'nearby',Restock:'restock',
  Ruler:'ruler',Search:'search',Settings:'gear',SliderKnob:'knob',Sort:'sort',Split:'split',Trash:'trash',
  Unfavorite:'unfavorite',VisibilityOff:'hide',VisibilityOn:'eye',CraftLock:'lock',UnequipBag:'returnBag'
};
const categories=['hat','chair','shield','heal','crystal','tools','blocks','misc','ring','grid','sword','helmet'];
const shared=new Set(['bag','hook','mount','gear','star','trash','ruler','search','pvp','sort','stack','heal','aim','jump','move']);

export function interfaceSymbol(group,key,themed) {
  let name;
  if(group==='MobileInventory')name=/^Category\d+$/.test(key)?categories[Number(key.slice(8))]:inventorySymbols[key];
  if(group==='MobileMenu'||group==='MenuChrome')name=menuSymbols[key];
  if(!name)return null;
  if(shared.has(name))return menuGlyph(name,themed);
  const t=new Tile(20),m=themed?bronze:metals[name]??blue,s=themed?mist:m,b=bronze;
  const j=themed?fire:jewels[name]??accent;
  const ink=m[0];
  const stamp=(x,y,rows,p=m)=>t.stamp(x,y,rows,p);
  const line=(x,y,u,v,c,w=1)=>t.line(x,y,u,v,c,w);
  const rect=(x,y,w,h,c)=>t.rect(x,y,w,h,c);
  const dot=(x,y,c)=>t.put(x,y,c);
  const edge=()=>t.outline(ink,1);
  const bevel=(x,y,w,h,p)=>{
    rect(x,y,w,h,p[1]);rect(x,y,w-1,h-1,p[3]);rect(x+1,y,w-2,1,p[5]);rect(x,y+1,1,h-2,p[4]);
  };
  const jewel=(x,y,p)=>stamp(x,y,['..4..','.543.','44321','.321.','..1..'],p);
  switch(name) {
    case 'play':
      stamp(5,2,['5..........','54.........','5443.......','54333......','5433322....','54333322...',
        '5433333222.','54333332221','54333332221','5433332221.','54333221...','5433221....','54321......','5321.......','31.........','1..........'],themed?bronze:green);
      break;
    case 'plus':case 'cancel':case 'accept': {
      const c=themed ? (name==='cancel'?fire:name==='accept'?moss:m) : (name==='cancel'?red:green);
      const bars=name==='cancel'?[[4,4,14,14],[4,14,14,4]]:
        name==='accept'?[[2,9,7,14],[7,14,15,4]]:[[9,3,9,15],[3,9,15,9]];
      for(const [x,y,u,v] of bars)line(x-1,y-1,u-1,v-1,c[1],4);
      for(const [x,y,u,v] of bars)line(x-1,y-1,u-1,v-1,c[4],3);
      for(const [x,y,u,v] of bars)line(x-1,y-1,u-1,v-1,c[5]);
      break;
    }
    case 'back':case 'undo':case 'redo':
      t.face(m[2],2,9,9,2,9,7,14,7,17,10,17,15,14,13,9,12,9,16);
      t.face(m[4],2,9,9,2,9,7,14,7,17,10,9,10,9,14);
      line(3,8,8,3,m[5]);rect(8,7,6,1,m[5]);
      if(name==='back'){rect(10,10,8,6,clear);rect(9,8,9,3,m[3]);rect(9,8,9,1,m[5]);}
      else{rect(14,10,3,5,m[2]);rect(12,14,4,2,m[1]);}
      if(name==='redo')for(let y=0;y<20;y++)for(let x=0;x<10;x++){
        const l=y*20+x,r=y*20+19-x;[t.p[l],t.p[r]]=[t.p[r],t.p[l]];
      }
      break;
    case 'copy':
      bevel(3,2,10,13,m);rect(5,4,6,9,s[1]);rect(6,5,10,13,ink);
      bevel(7,6,10,12,s);rect(9,9,6,1,s[1]);rect(9,12,4,1,s[1]);break;
    case 'quill':
      t.face(s[2],4,15,6,8,12,2,17,2,16,7,13,9,15,9,11,13);
      t.face(s[4],5,13,7,7,12,2,17,2,14,5,10,8);
      line(3,16,14,5,b[3],2);line(4,15,13,6,b[5]);rect(8,16,9,1,m[3]);break;
    case 'down':
      for(let y=0;y<7;y++)rect(3+y,7+y,14-y*2,1,m[y===0?5:y<4?4:2]);break;
    case 'seed':case 'sprout':
      t.oval(8,14,5,3,b[1]);t.oval(7,13,4,3,b[3]);rect(5,11,3,1,b[5]);
      line(8,12,11,6,moss[3],2);
      stamp(10,2,['...4443','..45432','.454322','343221.','32211..','11.....'],moss);
      if(name==='sprout')stamp(3,4,['4432..','35532.','.34321','..2221','....11'],moss);
      else{line(9,15,11,13,b[2]);dot(6,13,b[4]);}
      break;
    case 'heart':
      stamp(2,3,['..4443....4432..','.455443..433322.','4544433333333221','5444333333333221',
        '4433333333332221','3333333333322221','.33333333322221.','..333333322221..',
        '...2333322221...','....23322221....','.....222221.....','......2221......','.......11.......'],fire);break;
    case 'manaStar':case 'wisp':
      t.face(sky[2],9,1,12,7,18,9,12,12,9,18,7,12,1,9,7,7);
      t.face(sky[4],9,2,10,9,16,9,10,11,9,16,8,10,2,9,8,8);
      jewel(7,7,sky);rect(9,7,1,5,sky[5]);rect(7,9,5,1,sky[5]);break;
    case 'crown':
      stamp(2,4,['.......55.......','5.....4543.....5','54....4333....44','443..443332..443',
        '4433443333234432','3433333333333322','3433333223333322','.43333211233322.',
        '.32222211222221.','.15555544444321.','.43333333333321.','.21111111111111.'],b);
      jewel(7,8,j);break;
    case 'tools':
      line(3,15,13,5,b[1],3);line(3,15,12,6,b[3],2);
      line(5,5,15,15,b[1],3);line(5,5,15,15,b[3],2);
      t.face(s[2],2,7,7,2,11,5,5,10);line(2,6,7,2,s[5],2);line(3,8,8,3,s[3],2);
      t.face(m[3],10,2,15,3,18,6,18,11,16,8,12,5,9,4);line(10,2,15,3,m[5]);
      break;
    case 'touchpad':
      bevel(2,4,16,12,m);rect(4,6,12,6,j[1]);rect(4,13,5,1,m[5]);rect(10,13,5,1,m[5]);
      line(6,10,9,7,j[4]);line(9,10,12,7,j[3]);break;
    case 'key':case 'keyGold':case 'knob':case 'joystick':{
      const metal=name==='keyGold'?b:m;
      t.oval(10,12,7,5,metal[1]);t.oval(10,11,7,4,metal[3]);t.oval(10,10,6,4,metal[4]);t.oval(10,10,5,3,ink);
      if(name==='joystick'){
        line(9,11,12,5,s[1],3);line(9,10,12,5,s[4]);
        t.oval(13,5,4,3,j[1]);t.oval(12,4,3,2,j[3]);rect(11,3,2,1,j[4]);
      }else if(name==='knob'){
        t.oval(10,9,7,7,m[2]);t.oval(10,8,6,6,m[4]);t.oval(10,8,5,5,m[1]);jewel(8,6,j);
      }else{
        const [rim,face,shine]=!themed&&name==='key'?[m[3],m[5],m[4]]:[j[1],j[3],j[4]];
        t.oval(10,8,5,4,rim);t.oval(10,7,5,3,face);rect(7,5,5,1,shine);
      }
      break;
    }
    case 'wheel':case 'unbound':
      for(let n=0;n<8;n++){
        const a=n*Math.PI/4,x=Math.round(9+Math.sin(a)*7),y=Math.round(9+Math.cos(a)*7);
        bevel(x-1,y-1,3,3,name==='wheel'&&n===4?b:m);
      }
      if(name==='wheel')jewel(7,7,j);break;

    case 'house':
      rect(4,8,12,9,b[1]);rect(5,9,10,7,b[3]);rect(8,11,4,6,ink);
      rect(6,10,1,3,b[5]);rect(13,10,1,3,b[5]);rect(13,4,2,4,s[2]);
      for(let k=0;k<8;k++){rect(2+k,9-k,2,3,j[3]);rect(16-k,9-k,2,3,j[2]);}
      line(2,9,9,2,j[4]);break;
    case 'split':
      rect(8,8,4,8,s[3]);line(9,9,4,4,s[4],2);line(10,9,15,4,s[4],2);
      stamp(2,2,['55555','5443.','543..','53...','3....'],m);
      stamp(13,2,['55555','.3445','..345','...35','....3'],m);bevel(7,13,6,4,b);break;
    case 'kit':case 'chest':case 'nearby':case 'deposit':case 'depositAll':case 'loot':case 'lootAll':case 'restock':{
      const tools=name==='kit',arrow=/^(loot|deposit)/.test(name),y=arrow?9:6;
      const mat=tools?j:b;
      if(tools){bevel(6,2,8,5,s);rect(8,4,4,2,ink);}
      bevel(2,y+1,16,16-y,mat);rect(3,y,13,1,mat[4]);rect(2,y+4,16,2,ink);
      for(const x of [4,14]){rect(x,y+2,2,14-y,mat[1]);rect(x,y+2,1,14-y,mat[4]);}
      bevel(8,y+3,4,5,tools?b:s);rect(9,y+5,2,2,ink);
      if(arrow){
        const up=name.startsWith('loot');
        const arrows=name.endsWith('All')?[6,13]:[9];
        for(const x of arrows)for(let n=0;n<7;n++){
          const span=n<4?n:1;
          rect(x-span,up?2+n:8-n,span*2+1,1,n<2?s[5]:s[3]);
        }
      }
      if(name==='nearby'){jewel(13,2,tide);jewel(3,1,sky);}
      if(name==='restock'){line(4,5,15,5,j[3],2);stamp(11,1,['4....','43...','433..','4333.','43333','4333.','433..','43...'],j);}
      break;
    }
    case 'swapOn':case 'swapOff':
      bevel(2,3,7,7,s);bevel(11,10,7,7,b);stamp(10,2,['..4...','4444..','33333.','..3...'],tide);
      stamp(4,13,['...4..','.44444','..3333','...3..'],tide);
      if(name==='swapOff'){line(2,15,15,2,ink,3);line(2,15,15,2,fire[4],2);}
      break;
    case 'lock':
      t.oval(10,8,5,6,s[3]);t.oval(10,8,3,4,clear);bevel(3,8,14,9,b);
      t.oval(10,11,2,2,ink);rect(9,11,2,4,ink);break;
    case 'shield':
      for(let n=0;n<16;n++){
        const a=n<2?2-n:n<10?0:Math.floor((n-9)*1.2);
        rect(2+a,2+n,16-2*a,1,m[n===0?5:3]);
        if(n>1&&n<14&&a<6)rect(4+a,2+n,12-2*a,1,j[n===2?1:2]);
      }
      line(2,5,2,10,m[5]);line(3,12,8,16,m[4]);break;
    case 'plate':case 'shirt':{
      const c=name==='plate'?s:j;
      stamp(2,3,['..443......344..','.455321..123443.','4544433223344432','4433333333333322',
        '4334333333323322','3324333333322321','2214333333322111','...4322222222...',
        '...4333333322...','...4333333222...','...4322222221...','...3333333221...',
        '...2222222211...'],c);
      if(name==='plate'){stamp(6,6,['44....44','344..443','.344443.','..3333..'],m);jewel(8,7,j);}
      else{rect(6,13,8,2,b[2]);rect(9,13,2,2,b[5]);}break;
    }
    case 'helmet':case 'hat':
      if(name==='hat'){
        bevel(5,3,10,10,j);rect(4,10,12,2,b[3]);bevel(2,12,16,4,j);jewel(11,8,b);
      }else{
        stamp(3,2,['....544443....','..5544443322..','.544443333322.','54443333333222','44333333332222',
          '43333333222222','33211111111222','331........122','321...22...122','321...22...122',
          '322..1321..122','3221..32..1221','.221..21..121.','.21........11.'],s);
        rect(9,3,2,8,m[4]);rect(4,7,12,2,m[3]);jewel(8,5,j);
      }break;
    case 'boots':case 'trousers':
      for(let side of [false,true])t.stamp(3,3,name==='boots'?
        ['..54443','..43332','..22221','..43332','..33332','..33222','..32222','..22221','..43332',
        '.433322','4333322','3333222','2222211','1111111']:
        ['..54444','..43333','..22222','..43333','..33332','..33332','..33221','..33221',
          '.433221','.433221','.333221','.333221','.222111'],name==='boots'?s:j,side);
      break;
    case 'ring':case 'pendant':
      t.oval(10,11,6,6,b[2]);t.oval(9,10,5,5,b[4]);t.oval(10,11,4,4,clear);
      if(name==='ring'){bevel(6,3,8,4,b);jewel(7,2,j);}
      else{line(5,3,9,13,b[3]);line(15,3,10,13,b[3]);jewel(8,12,j);}
      break;
    case 'coin':
      t.oval(10,10,6,8,b[1]);t.oval(9,9,6,7,b[4]);t.oval(9,9,4,5,b[2]);
      stamp(7,6,['..5..','.545.','54443','.343.','..3..','..3..'],b);break;
    case 'ammo':
      line(4,15,14,4,b[2],2);line(4,15,14,4,b[4]);
      stamp(10,2,['...4555','..45444','.454443','544433.','44332..','..32...'],s);
      stamp(2,12,['..42..','.4432.','44332.','4322..','.21...'],j);break;
    case 'dye':
      bevel(6,2,8,4,b);rect(7,6,6,3,s[2]);bevel(4,8,12,9,s);rect(5,10,10,6,j[2]);
      rect(5,10,10,1,j[4]);rect(6,11,2,3,s[5]);break;
    case 'cart':
      for(const x of [6,13]){t.oval(x,15,2,2,s[1]);dot(x,15,s[4]);}
      t.face(s[2],2,6,18,6,15,14,5,14);rect(2,6,16,2,s[4]);rect(5,9,10,2,m[3]);break;
    case 'paw':
      for(let [x,y]of [[3,8],[7,5],[12,5],[16,8]]){t.oval(x,y,1,2,s[3]);dot(x,y-1,s[5]);}
      t.oval(9,13,5,3,s[3]);t.oval(9,11,3,2,s[4]);rect(7,12,6,2,s[4]);break;
    case 'grid':case 'blocks':
      if(name==='grid')for(let x of [3,8,13])for(let y of [3,8,13])bevel(x,y,4,4,x===8&&y===8?b:s);
      else for(let r=0;r<3;r++)for(let x of r===1?[2,8,14]:[4,11])bevel(x,4+4*r,x===14?4:6,4,m);
      break;
    case 'misc':
      for(let x of [4,10,16])t.oval(x,10,2,2,m[4]);break;
    case 'chair':
      bevel(4,2,4,14,b);bevel(4,9,12,4,b);rect(12,13,3,4,b[2]);rect(5,4,2,4,j[3]);break;
    case 'crystal':
      t.face(j[2],3,8,6,3,14,3,17,8,10,17);t.face(j[4],3,8,6,3,10,3,7,8,10,16);
      line(4,8,16,8,j[1]);line(7,4,12,4,s[5]);break;
    case 'anvil':
      rect(2,5,16,3,s[4]);rect(3,8,13,2,s[2]);rect(7,10,6,4,s[2]);bevel(4,14,12,3,s);break;
    case 'sword':
      line(4,14,15,3,s[1],3);line(5,12,15,2,s[4],3);line(5,12,15,2,s[5]);
      line(3,15,6,12,b[3],2);line(3,9,9,15,b[4],2);break;
    case 'link':
      for(let [x,y] of [[7,12],[12,7]]){t.oval(x,y,4,4,m[3]);t.oval(x,y,2,2,clear);}
      line(7,12,12,7,m[5],2);break;
    case 'eye':case 'hide':
      t.face(s[3],1,10,5,5,14,5,18,10,14,15,5,15);t.oval(10,10,4,4,j[3]);
      t.oval(10,10,2,3,ink);rect(8,8,2,2,s[5]);
      if(name==='hide')line(3,15,15,3,fire[4],2);
      break;
    case 'unfavorite':case 'returnBag':{
      const base=menuGlyph(name==='unfavorite'?'star':'bag',themed);
      t.p=base.p.slice();
      if(name==='unfavorite'){line(3,15,15,3,ink,3);line(3,15,15,3,fire[4],2);}
      else stamp(5,8,['....55....','...5443...','..544333..','.54433333.','...4333...','...4333...','...3222...'],s);
      return t;
    }
    default: throw Error('Unmapped interface symbol '+name);
  }
  return edge();
}
