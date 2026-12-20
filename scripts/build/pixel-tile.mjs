export const ramp = s => s.split(' ').map(v => '#' + v);
export const gold = ramp('170d19 492029 834024 c4742c f0ab38 ffde65 fff7ab fffff0');
export const ruby = ramp('160b19 3b0d20 730f25 a81229 dd1d38 fa3a49 ff806a fff2b1');
export const steel = ramp('100c19 28192b 4b3343 7b5b62 b3847c d8afa0 ffe6c7 fffbed');
export const silver = ramp('110d21 2d203b 543952 796484 ad98ba e1d7df fff5e8 ffffff');
export const clear = '#00000000';

export class Tile {
  constructor(n) {
    this.n = n;
    this.p = Array(n*n).fill(clear);
  }
  put(x,y,c) {
    if (x>=0 && y>=0 && x<this.n && y<this.n) this.p[y*this.n+x] = c;
  }
  rect(x,y,w,h,c) {
    for (let j=y;j<y+h;j++) for (let i=x;i<x+w;i++) this.put(i,j,c);
  }
  line(x,y,u,v,c,w=1) {
    const span = Math.max(1,Math.abs(u-x),Math.abs(v-y));
    for (let i=0;i<=span;i++) this.rect(Math.round(x+(u-x)*i/span),Math.round(y+(v-y)*i/span),w,w,c);
  }
  // Fill a polygon on pixel centres. Both endpoints belong to the same face.
  face(c,...points) {
    for(let y=0;y<this.n;y++) {
      const cuts=[];
      for(let i=0,j=points.length-2;i<points.length;j=i,i+=2) {
        const [x1,y1,x2,y2]=[points[j],points[j+1],points[i],points[i+1]];
        if((y1>y)!==(y2>y)) cuts.push(x1+(y-y1)*(x2-x1)/(y2-y1));
      }
      cuts.sort((a,b)=>a-b);
      for(let i=1;i<cuts.length;i+=2)
        for(let x=Math.ceil(cuts[i-1]);x<=cuts[i];x++) this.put(x,y,c);
    }
  }
  oval(x,y,w,h,c) {
    for(let j=-h;j<=h;j++) {
      const half=Math.round(w*Math.sqrt(1-j*j/(h*h)));
      this.rect(x-half,y+j,half*2+1,1,c);
    }
  }
  outline(c,weight=2) {
    const copy=this.p.slice();
    copy.forEach((color,i)=>{
      if(color===clear) return;
      const x=i%this.n,y=Math.floor(i/this.n);
      for(let j=-weight;j<=weight;j++) for(let k=-weight;k<=weight;k++)
        if(j*j+k*k<=weight*weight+1 && copy[(y+j)*this.n+x+k]===clear) this.put(x+k,y+j,c);
    });
    return this;
  }
  padded(margin) {
    const tile=new Tile(this.n+2*margin);
    this.p.forEach((c,i)=>tile.put(margin+i%this.n,margin+Math.floor(i/this.n),c));
    return tile;
  }
  stamp(x,y,rows,colors,flipX=false,flipY=false) {
    rows.forEach((row,j) => [...row].forEach((ch,i) => {
      if (ch!=='.') this.put(flipX ? this.n-x-i-1 : x+i,flipY ? this.n-y-j-1 : y+j,colors[ch]);
    }));
  }
  // Stepped corners stay inside the non-stretching parts of nine-slice art.
  box(d,cut,c) {
    for (let y=d;y<this.n-d;y++) {
      const x = d+Math.max(0,cut-Math.min(y-d,this.n-d-y-1));
      this.rect(x,y,this.n-2*x,1,c);
    }
  }
  op() {
    const colors = [...new Set([clear,...this.p])];
    if (colors.length>256 || colors.includes(undefined)) throw Error('Invalid palette');
    const index = new Map(colors.map((c,i) => [c,i]));
    return ['pixels',this.n,this.n,colors,Buffer.from(this.p.map(c=>index.get(c))).toString('base64')];
  }
}
