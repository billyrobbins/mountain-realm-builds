import gzip,struct,sys,re,json,numpy as np
src=open('/mnt/project-files/tools/r.py').read()
ns={};exec(src.split("f=sys.argv[1]")[0],ns)
NAT=re.compile(r'^(air|cave_air|structure_void|light|grass_block|dirt|coarse_dirt|rooted_dirt|podzol|mycelium|mud|sand|red_sand|gravel|clay|stone|water|lava|bubble_column|short_grass|tall_grass|fern|large_fern|dead_bush|bush|firefly_bush|snow|snow_block|powder_snow|ice|packed_ice|vine|glow_lichen|seagrass|tall_seagrass|kelp|kelp_plant|lily_pad|moss_block|moss_carpet|pale_moss_block|pale_moss_carpet|dandelion|poppy|azure_bluet|oxeye_daisy|cornflower|allium|blue_orchid|lily_of_the_valley|leaf_litter|wildflowers|pink_petals|sugar_cane|brown_mushroom|red_mushroom|sweet_berry_bush|netherrack)$|_leaves$')
def load(f,anchor):
    d=ns['parse'](gzip.open(f).read());d=d.get('Schematic',d)
    W,H,L=d['Width'],d['Height'],d['Length']
    off=d.get('Offset')
    bl=d['Blocks'] if 'Blocks' in d else d
    pal=bl.get('Palette');data=bytes(bl.get('Data',d.get('BlockData')))
    a=np.frombuffer(data,np.uint8)
    end=(a&0x80)==0
    starts=np.r_[0,np.nonzero(end)[0][:-1]+1]
    pos=np.arange(len(a))-np.repeat(starts,np.diff(np.r_[starts,len(a)]))
    vals=np.add.reduceat((a&0x7f).astype(np.int64)<<(7*pos),starts)
    built=np.zeros(max(pal.values())+1,bool)
    for k,v in pal.items():
        built[v]=not NAT.search(k.replace('minecraft:','').split('[')[0])
    m=built[vals].reshape(H,L,W)
    x0,y0,z0=(anchor[i]+off[i] for i in range(3))
    return x0,z0,m.sum(axis=0),off
sets={'deepwall_road':(['deepwall/schem/deepwall_road.schem'],(-9831,78,-3215)),
'hm_east':([f'hollowmere-east/schem/hm_east_{k}_of_4.schem' for k in range(1,5)],(-3980,75,-2290)),
'old_forest':([f'old-forest/schem/old_forest_{k}_of_4.schem' for k in range(1,5)],(-3412,64,-2374)),
'eastroad':([f'east-roads/schem/eastroad_{k}_of_6.schem' for k in range(1,7)],(7016,133,8770))}
out={}
for n,(fs,an) in sets.items():
    cols=[]
    for f in fs:
        x0,z0,c,off=load('/mnt/project-files/'+f,an)
        zs,xs=np.nonzero(c)
        cols.append(np.stack([xs+x0,zs+z0],1))
        print(n,f.split('/')[-1],'off',off,'x',xs.min()+x0,xs.max()+x0,'z',zs.min()+z0,zs.max()+z0,len(xs))
    np.save(n+'.npy',np.unique(np.concatenate(cols),axis=0))
