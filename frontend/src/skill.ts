export async function readSkillZip(file: File){
 if(!file||!file.name.toLowerCase().endsWith('.zip'))throw new Error('请选择 ZIP 文件。');
 if(file.size>5*1024*1024)throw new Error('演练版支持最大 5 MB 的 ZIP 文件。');
 const raw=new Uint8Array(await file.arrayBuffer()), view=new DataView(raw.buffer);
 const u16=(i: number)=>view.getUint16(i,true),u32=(i: number)=>view.getUint32(i,true);
 const text=new TextDecoder('utf-8',{fatal:true});
 let end=raw.length-22;
 for(;end>=Math.max(0,raw.length-65557);end--)if(u32(end)===0x06054b50&&end+22+u16(end+20)===raw.length)break;
 if(end<Math.max(0,raw.length-65557)||u16(end+4)||u16(end+6))throw new Error('这不是可读取的 ZIP 文件。');
 let pos=u32(end+16), found=[];
 const count=u16(end+10);
 if(count>300||pos+u32(end+12)>end)throw new Error('ZIP 目录内容不可读取。');
 for(let i=0;i<count;i++){
   if(pos+46>end||u32(pos)!==0x02014b50)throw new Error('ZIP 目录内容不可读取。');
   const nameLength=u16(pos+28), next=pos+46+nameLength+u16(pos+30)+u16(pos+32);
   if(next>end)throw new Error('ZIP 目录内容不可读取。');
   const name=text.decode(raw.subarray(pos+46,pos+46+nameLength));
   if(name.startsWith('/')||name.includes('\\')||name.split('/').includes('..'))throw new Error('ZIP 中含有不允许的文件路径。');
   if(/^(?:[^/]+\/)?SKILL\.md$/.test(name)&&!name.startsWith('__MACOSX/')){
     found.push({method:u16(pos+10),flag:u16(pos+8),size:u32(pos+20),plain:u32(pos+24),start:u32(pos+42)});
   }
   pos=next;
 }
 if(found.length!==1)throw new Error('ZIP 根目录或一级子目录须包含一份 SKILL.md。');
 const {method,flag,size,plain,start}=found[0];
 if((flag&1)||plain>64*1024||start+30>raw.length||u32(start)!==0x04034b50)throw new Error('SKILL.md 不可读取或超过 64 KB。');
 const offset=start+30+u16(start+26)+u16(start+28);
 if(offset+size>raw.length)throw new Error('SKILL.md 内容不可读取。');
 const bytes=raw.subarray(offset,offset+size);
 let data: Uint8Array<ArrayBuffer> = bytes;
 if(method===8){
   const reader=new Blob([bytes]).stream().pipeThrough(new DecompressionStream('deflate-raw')).getReader();
   const parts: Uint8Array<ArrayBuffer>[]=[];let length=0;
   while(true){
     const {value,done}=await reader.read();if(done)break;
     length+=value.length;if(length>64*1024){await reader.cancel();throw new Error('解压后 SKILL.md 超过 64 KB。');}
     parts.push(value);
   }
   data=new Uint8Array(await new Blob(parts).arrayBuffer());
 }else if(method!==0){throw new Error('ZIP 压缩格式不受支持。');}
 if(data.length!==plain)throw new Error('SKILL.md 内容不完整。');
 const body=text.decode(data).replace(/\r\n/g,'\n').replace(/^\uFEFF/,'');
 const header=body.match(/^---\n([\s\S]*?)\n---(?:\n|$)/);
 const name=header?.[1].match(/^name:\s*(\S[^\n]*)$/m)?.[1].trim();
 const description=header?.[1].match(/^description:\s*(\S[^\n]*)$/m)?.[1].trim();
 if(!header||!name||name.length>80||!description||!body.slice(header[0].length).trim())throw new Error('SKILL.md 须包含 name、description 和说明正文。');
 return {name,package:file.name,body:body.slice(header[0].length).trim()};
}
