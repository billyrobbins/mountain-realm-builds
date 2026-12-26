import numpy as np,json
from shapely.geometry import MultiPoint,Polygon,MultiPolygon,box,LineString
from shapely.ops import unary_union,nearest_points
R={ # road regions: (x0,z0,x1,z1), footprint set
'deepwall-road':((-9791,-3250,-9370,-3180),'deepwall_road'),
'hollowmere-eastlane':((-4125,-2700,-3962,-2441),'hm_east'),
'hollowmere-east-road':((-3990,-2440,-3515,-2270),'hm_east'),
'hedge-road':((-3430,-2470,-3035,-2230),'old_forest'),
'old-forest-bridges':((-3040,-2290,-2800,-2235),'old_forest')}
def b(n,a,c,d,e): R['eastroad-'+n]=((a,c,d,e),'eastroad')
for n,v in dict(a1=(7004,8716,7169,8785),a2=(7144,8618,7282,8741),a3=(7257,8592,7424,8643),a4=(7399,8554,7554,8629),a5=(7529,8498,7689,8579),a6=(7664,8420,7815,8523),a7=(7790,8353,7949,8445),a8=(7924,8301,8085,8378),a9=(8060,8258,8226,8326),a10=(8201,8221,8362,8283),a11=(8337,8072,8373,8246),a12=(8348,8068,8374,8097),b1=(8786,8050,8932,8146),b2=(8907,8121,9039,8240),b3=(9014,8215,9135,8353),b4=(9110,8328,9245,8455),b5=(9220,8430,9330,8578),b6=(9305,8553,9437,8682),b7=(9412,8657,9522,8804),b8=(9497,8779,9606,8912)).items(): b(n,*v)
for n,v in {'fallen-head':(7572,8513,7612,8553),'orc-waystation':(9204,8449,9244,8489),'river-city':(7950,8245,8120,8362),'old-garden':(7680,8444,7720,8484),'toll-tower':(8986,8168,9026,8208),'rest-house':(7176,8704,7216,8744),'watchtower':(7247,8633,7287,8673)}.items(): b(n,*v)
fp={k:np.load(k+'.npy') for k in {v[1] for v in R.values()}}
full={}
for k,p in fp.items():
    q=p[np.lexsort((p[:,0],p[:,1]))]
    br=np.r_[0,np.nonzero((np.diff(q[:,1])!=0)|(np.diff(q[:,0])>3))[0]+1,len(q)]
    g=unary_union([box(q[i,0]-.5,q[i,1]-.5,q[j-1,0]+.5,q[i,1]+.5) for i,j in zip(br[:-1],br[1:])]).simplify(.8).buffer(5.5,quad_segs=2)
    parts=list(g.geoms) if g.geom_type=='MultiPolygon' else [g]
    parts=[Polygon(q.exterior) for q in parts]
    u=unary_union(parts); parts=list(u.geoms) if u.geom_type=='MultiPolygon' else [u]
    print(k,'parts',[ (int(q.area),[int(v) for v in q.bounds]) for q in parts])
    full[k]=unary_union(parts)
out={}
for n,(bx,k) in R.items():
    x0,z0,x1,z1=bx
    g=full[k].intersection(box(x0,z0,x1,z1))
    parts=list(g.geoms) if hasattr(g,'geoms') else [g]
    parts=[Polygon(q.exterior) for q in parts if q.geom_type=='Polygon' and q.area>60]
    n0=len(parts)
    while len(parts)>1:
        a=parts.pop(0); j=min(range(len(parts)),key=lambda i:a.distance(parts[i])); c=parts.pop(j)
        p,q=nearest_points(a,c)
        link=LineString([p,q]).buffer(4,cap_style='square') 
        u=unary_union([a,c,link]); parts.insert(0,Polygon(u.exterior) if u.geom_type=='Polygon' else max(u.geoms,key=lambda t:t.area))
    s=parts[0].simplify(2.0)
    pts=[]
    for x,z in s.exterior.coords[:-1]:
        t=(int(round(x)),int(round(z)))
        if not pts or pts[-1]!=t: pts.append(t)
    out[n]=pts
    P=Polygon(pts)
    cells=fp[k]; cells=cells[(cells[:,0]>=x0)&(cells[:,0]<=x1)&(cells[:,1]>=z0)&(cells[:,1]<=z1)]
    import shapely
    miss=int((~shapely.intersects_xy(P.buffer(0.5),cells[:,0],cells[:,1])).sum())
    print(f'{n:22s} parts={n0} pts={len(pts)} old={(x1-x0+1)*(z1-z0+1)} new={int(P.area)} valid={P.is_valid} built={len(cells)} uncovered={miss}')
# built columns outside every road box
for k,c in fp.items():
    inside=np.zeros(len(c),bool)
    for n,(bx,kk) in R.items():
        if kk==k: inside|=(c[:,0]>=bx[0])&(c[:,0]<=bx[2])&(c[:,1]>=bx[1])&(c[:,1]<=bx[3])
    o=c[~inside]; print(k,'outside road boxes',len(o), (o.min(0).tolist(),o.max(0).tolist()) if len(o) else '')
json.dump(out,open('poly.json','w'),separators=(',',':'))
P=Polygon(out['hollowmere-east-road']);from shapely.geometry import Point
print('billy inside',P.contains(Point(-3905,-2367)),P.distance(Point(-3905,-2367)))
print(len(open('poly.json').read()))
