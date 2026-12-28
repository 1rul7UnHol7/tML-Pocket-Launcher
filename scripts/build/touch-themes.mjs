// Compile the built-in interfaces in lockstep. Layout snapshots, user
// overrides and PE imports continue to address the original texture names.
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { icon } from './touch-glyphs.mjs';
import { button, roundButton, imprint, joystick, calamity, thorn } from './calamity-art.mjs';
import { interfaceFrame } from './interface-frames.mjs';
import { interfaceSymbol } from './interface-symbols.mjs';
import { settingsSymbol } from './settings-art.mjs';
import { radialDial, radialDivider, radialFocus, radialGlyph, radialHub } from './radial-art.mjs';
import { fargo } from './fargo-art.mjs';
import { gold } from './pixel-tile.mjs';

const stock=JSON.parse(readFileSync(0,'utf8'));
const target=process.argv[2];
const actions={
  Jump:'jump', GrappleHook:'hook', GrappleHookIdle:'hook', Mount:'mount',
  Heal:'heal', Mana:'mana', Buff:'buff', QuickPotions:'potions', Chat:'chat', Map:'map',
  SmartCursor:'smart', SmartCursorOff:'manual', TargetLockOn:'locked', TargetLockOff:'target',
  ZoomIn:'zoomIn', ZoomInPlus:'zoomIn', ZoomOut:'zoomOut', ZoomPair:'zooms',
  AimOnlyMode:'aim', AimUseMode:'aimUse', BackpackIcon:'bag', Settings:'gear'
};
const layers={
  PhoneJumpGlyph:'jump', MoveJumpHint:'jump', MoveJumpHintOriginal:'jump',
  PhoneGrappleGlyph:'hook', PhoneEmptyGrappleGlyph:'hook', PhoneMountGlyph:'mount',
  PhoneZoomInGlyph:'zoomIn', PhoneZoomOutGlyph:'zoomOut', PhoneInventoryGlyph:'bag',
  PhoneMenuGlyph:'gear', PhoneAimCross:'aim', PhoneAimModeGlyph:'aimUse', PerformanceGlyph:'performance',
  PhoneInteractGlyph:'hand', PhoneTargetGlyph:'target', PhoneTargetLockedGlyph:'locked',
  PhoneSmartCursorGlyph:'manual', PhoneSmartCursorOnGlyph:'smart', ChatBubble:'chat',
  MapStyle:'pin', RadialBuff:'buff', DirectionalArrowsOriginal:'move',
  PhoneSwapGlyph:'swap', DashGlyph:'dash', DashGlyphLeft:'dashLeft', TrackpadGlyph:'pointer', KeyboardGlyph:'keyboard'
};
const sizes=n=>[n,n];
// The backing bitmap is an integer multiple of the original grid to avoid
// interpolation at native game scale. Each complete button is a single tile.
const art=(tile,scale=3)=>[sizes(tile.n*scale),sizes(tile.n),[tile.op()]];
const fills={PhoneGreenCircle:'green',PhonePurpleCircle:'purple',PhoneTealCircle:'teal',
  PhoneYellowCircle:'yellow',PhonePressedCircle:'yellow',ItemButtonFrame:'purple'};
const sticks=new Set(['JoystickPad','JoystickPadOriginal','JoystickFrame','JoystickBase',
  'PhoneGrapplePad','PhoneRadialRing','JoystickKnob','JoystickKnobBaseOriginal','AttackAimOnly','AttackAimUse']);

function build(path,recipe,themed) {
  const [group,k]=path.split('/');
  const [size]=recipe;
  if(group==='Items') return art(icon(({Item_28:'heal',Item_110:'mana',Item_2349:'buff'})[k],themed));
  if(group==='MobileControls') {
    if(k==='PhoneRadialGlyph')return art(radialGlyph(themed));
    // Older manifests resolve PhoneGrapplePad through JoystickBase. Keep
    // both names identical without changing the movement and aim pads.
    if(themed&&(k==='PhoneGrapplePad'||k==='JoystickBase'))return art(button(),6);
    if(sticks.has(k)) return art(joystick(k,themed));
    if(fills[k])return art(themed?button(/Pressed|Yellow/.test(k)):roundButton(fills[k]));
    if(actions[k]){
      const kind=actions[k],mark=icon(kind,themed);
      if(!themed && (k==='BackpackIcon'||k==='Settings'))return art(mark);
      const fill=['hook','mount'].includes(kind)?'green':
        ['heal','mana','buff'].includes(kind)?'purple':'teal';
      const plate=themed?button(k==='TargetLockOn'):roundButton(fill);
      return art(imprint(plate,mark));
    }
  }
  if(group==='MobileHud' && k==='Toolbar' && themed)return art(button());
  if(group==='MobileHud' && /^(Map|Minimap|Chat)(Selected)?$/.test(k)) {
    const kind=k.startsWith('Chat')?'chat':k.startsWith('Map')?'map':'pin';
    const tile=icon(kind,themed);
    if(k.endsWith('Selected')) {
      // A warm illuminated edge keeps the state legible on both backgrounds.
      tile.outline(gold[5],1);
    }
    return art(tile);
  }
  if(group==='MenuChrome'||group==='MobileMenu'&&k.startsWith('Pause')) {
    const symbol=settingsSymbol(k,themed);
    if(symbol)return art(symbol);
  }
  if(group==='MobileControls' && layers[k])return art(icon(layers[k],themed));
  if(group==='MobileMenu' && k==='EditorRadialRing')return art(joystick(k,themed));
  if(!themed&&path==='MobileHud/Toolbar')return [sizes(90),recipe[1],recipe[2]];
  const frame=interfaceFrame(group,k,size,themed);
  if(frame)return frame;
  const symbol=interfaceSymbol(group,k,themed);
  if(symbol)return art(symbol);
  // Nine-slice edges and sheet UVs reference absolute pixels.
  return themed?calamity(path,recipe):recipe;
}

const pc={},mod={};
for(const [path,recipe] of Object.entries(stock)) {
  pc[path]=build(path,recipe,false);
  mod[path]=build(path,recipe,true);
}
for(const [pack,red] of [[pc,false],[mod,true]]) {
  pack['Radial/Dial']=art(radialDial(red),2);
  pack['Radial/Hub']=art(radialHub(red));
  pack['Radial/Divider']=art(radialDivider(red));
  for(let count=4;count<=12;count++)
    pack['Radial/Focus'+count]=art(radialFocus(red,count),2);
}
// These two composite actions have no standalone symbol in the PE manifest.
// Reuse the exact inset of the stock button when its frame changes shape.
for(const name of ['ZoomPair','QuickPotions']) {
  pc['ControlInsets/'+name]=art(icon(actions[name],false));
  mod['ControlInsets/'+name]=art(icon(actions[name],true));
}
// These existing PE layers now have a separate settings drawing in each
// built-in theme. Keep the control editor's MobileMenu copies independent.
for(const name of ['Row','PreviewSelected','ToggleOff','CharacterVoice']) {
  const path='MenuChrome/'+name;
  const recipe=stock['MobileMenu/'+name];
  pc[path]=build(path,recipe,false);
  mod[path]=build(path,recipe,true);
}
// Chat stretches the toolbar into a panel. Keep the gameplay button separate.
pc['MenuIcons/MobileHud/Toolbar']=interfaceFrame('MobileHud','Toolbar',sizes(90),false);
mod['MobileHud/Thorn']=art(thorn(),2);
mod['MobileHud/ToolbarSelected']=art(button(true));
for(const [name,id] of Object.entries({LootAllToBag:'LootAll',DepositAllToChest:'DepositAll',RestockBackpack:'Restock'}))
  mod['MobileInventory/'+name]=mod['MobileInventory/'+id];
writeFileSync(target,JSON.stringify(pc));
writeFileSync(join(dirname(target),'calamity-drawings.json'),JSON.stringify(mod));
const souls={};
for(const [path,recipe] of Object.entries(mod)) {
  const [,key]=path.split('/');
  souls[path]=fargo(path,recipe,actions[key]);
}
writeFileSync(join(dirname(target),'fargo-drawings.json'),JSON.stringify(souls));
