// grey.js <in.png> <out.png>: an 8-bit grey picture (the red channel), each row with the filter that packs best
const fs=require('fs'),zlib=require('zlib');const [IN,OUT]=process.argv.slice(2);
const d=fs.readFileSync(IN);let p=8,id=[],w,h,ct;while(p<d.length){const n=d.readUInt32BE(p),t=d.toString('latin1',p+4,p+8),c=d.subarray(p+8,p+8+n);if(t==='IHDR'){w=c.readUInt32BE(0);h=c.readUInt32BE(4);ct=c[9]}if(t==='IDAT')id.push(c);p+=12+n}
const ch=ct===6?4:ct===2?3:1,raw=zlib.inflateSync(Buffer.concat(id)),row=w*ch,o=Buffer.alloc(h*row);let q=0;
for(let y=0;y<h;y++){const ft=raw[q++],y0=y*row;for(let x=0;x<row;x++){const v=raw[q++],a=x>=ch?o[y0+x-ch]:0,b=y?o[y0-row+x]:0,c=x>=ch&&y?o[y0-row+x-ch]:0;let r;
 if(ft===0)r=v;else if(ft===1)r=v+a;else if(ft===2)r=v+b;else if(ft===3)r=v+((a+b)>>1);else{const pp=a+b-c,pa=Math.abs(pp-a),pb=Math.abs(pp-b),pc=Math.abs(pp-c);r=v+(pa<=pb&&pa<=pc?a:pb<=pc?b:c)}o[y0+x]=r&255}}
const g=Buffer.alloc(w*h);for(let i=0;i<w*h;i++)g[i]=o[i*ch];
const out=Buffer.alloc(h*(w+1));const cand=[0,1,2,3,4].map(()=>Buffer.alloc(w));
for(let y=0;y<h;y++){let best=1e18,bi=0;for(let f=0;f<5;f++){let s=0;const c=cand[f];for(let x=0;x<w;x++){const i=y*w+x,v=g[i],a=x?g[i-1]:0,b=y?g[i-w]:0,e=x&&y?g[i-w-1]:0;let r;
  if(f===0)r=v;else if(f===1)r=v-a;else if(f===2)r=v-b;else if(f===3)r=v-((a+b)>>1);else{const pp=a+b-e,pa=Math.abs(pp-a),pb=Math.abs(pp-b),pc=Math.abs(pp-e);r=v-(pa<=pb&&pa<=pc?a:pb<=pc?b:e)}
  r&=255;c[x]=r;s+=r<128?r:256-r}if(s<best){best=s;bi=f}}out[y*(w+1)]=bi;cand[bi].copy(out,y*(w+1)+1)}
const T=[];for(let n=0;n<256;n++){let c=n;for(let k=0;k<8;k++)c=c&1?0xEDB88320^(c>>>1):c>>>1;T[n]=c>>>0}
const crc=b=>{let c=0xFFFFFFFF;for(const x of b)c=T[(c^x)&255]^(c>>>8);return(c^0xFFFFFFFF)>>>0};
const ck=(t,c)=>{const b=Buffer.alloc(12+c.length);b.writeUInt32BE(c.length,0);b.write(t,4,'latin1');c.copy(b,8);b.writeUInt32BE(crc(b.subarray(4,8+c.length)),8+c.length);return b};
const ih=Buffer.alloc(13);ih.writeUInt32BE(w,0);ih.writeUInt32BE(h,4);ih[8]=8;ih[9]=0;
fs.writeFileSync(OUT,Buffer.concat([Buffer.from([137,80,78,71,13,10,26,10]),ck('IHDR',ih),ck('IDAT',zlib.deflateSync(out,{level:9,memLevel:9})),ck('IEND',Buffer.alloc(0))]));
let used=0;for(let y=0;y<h;y++)for(let x=0;x<w;x++)if(g[y*w+x]>2){used=y;break}
console.log(w+'x'+h,'last used row',used,'file',fs.statSync(OUT).size);
