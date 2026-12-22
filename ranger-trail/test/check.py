import json,sys
sys.path.insert(0,sys.argv[1]); from schem import *
s=json.load(open('/mnt/project-files/veilfall/stats.json'))['spots']
for q in s['signs']:
    x,y,z=q['p'][0]+8560,q['p'][1],q['p'][2]+8568
    print(q['id'],q['sign'],'| obj',g(x,y,z-2),g(x,y+1,z-2),'| stand',g(x,y-1,z),g(x,y,z),g(x,y+1,z))
for n,p in [('captain',(8638,101,8569)),('stand shard',(8640,102,8568)),('gate',(8547,78,8569)),('A',(8417,75,8664)),('B',(8410,74,8590)),('C',(8414,73,8417)),('D',(8672,139,8602)),('Stop S',(8573,136,8652)),('Sfoot',(8549,79,8722)),('Ntop',(8548,135,8476)),('Nfoot',(8529,78,8406))]:
    x,y,z=p; print(n,[g(x,y+d,z) for d in (-2,-1,0,1,2)])
