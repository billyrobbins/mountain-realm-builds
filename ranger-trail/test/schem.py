import gzip,struct,sys,json
def rd(b,i,t):
    if t==1: return b[i],i+1
    if t==2: return struct.unpack_from('>h',b,i)[0],i+2
    if t==3: return struct.unpack_from('>i',b,i)[0],i+4
    if t==4: return struct.unpack_from('>q',b,i)[0],i+8
    if t==5: return 0,i+4
    if t==6: return 0,i+8
    if t==7: n=struct.unpack_from('>i',b,i)[0]; return b[i+4:i+4+n],i+4+n
    if t==8: n=struct.unpack_from('>H',b,i)[0]; return b[i+2:i+2+n].decode(),i+2+n
    if t==9:
        et=b[i]; n=struct.unpack_from('>i',b,i+1)[0]; i+=5; out=[]
        for _ in range(n): v,i=rd(b,i,et); out.append(v)
        return out,i
    if t==10:
        d={}
        while True:
            tt=b[i]; i+=1
            if tt==0: return d,i
            n=struct.unpack_from('>H',b,i)[0]; name=b[i+2:i+2+n].decode(); i+=2+n
            d[name],i=rd(b,i,tt)
    if t==11: n=struct.unpack_from('>i',b,i)[0]; return list(struct.unpack_from('>%di'%n,b,i+4)),i+4+4*n
    if t==12: n=struct.unpack_from('>i',b,i)[0]; return [],i+4+8*n
W={}
ANCHOR=(8419,68,8359)
for k in (1,2,3):
    b=gzip.open('/mnt/project-files/veilfall/schem/veilfall_%d_of_3.schem'%k).read()
    root,_=rd(b,3+struct.unpack_from('>H',b,1)[0],10)
    s=root.get('Schematic',root)
    blocks=s.get('Blocks',s)
    pal={v:n for n,v in blocks['Palette'].items()}
    data=blocks.get('Data',s.get('BlockData'))
    Wd,H,L=s['Width'],s['Height'],s['Length']; off=s.get('Offset',[0,0,0])
    i=0; idx=0
    while i<len(data):
        v=0;sh=0
        while True:
            c=data[i];i+=1;v|=(c&127)<<sh;sh+=7
            if c<128: break
        n=pal[v]
        if n!='minecraft:structure_void':
            y,r=divmod(idx,Wd*L); z,x=divmod(r,Wd)
            W[(ANCHOR[0]+off[0]+x,ANCHOR[1]+off[1]+y,ANCHOR[2]+off[2]+z)]=n.replace('minecraft:','')
        idx+=1
def g(x,y,z): return W.get((x,y,z),'(ground)')
