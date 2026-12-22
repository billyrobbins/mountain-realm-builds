import json
s=json.load(open('/mnt/project-files/veilfall/stats.json'))
W=lambda p,dz=0:[p[0]+8560,p[1],p[2]+8568+dz]
sp=s['spots']
def L(v): return '['+', '.join(str(a) for a in v)+']'
o=[]
o.append("""# RangerTrail. World coordinates. Made by make_config.py from veilfall/stats.json.
world: world

# ---- walk-to-unlock places. Add another capital here and it unlocks the same way. ----
places:
  veilfall:
    name: "Veilfall Refuge"
    subtitle: "You found the rangers' hidden refuge"
    warp: veilfall
    # walking IN from outside (not flying, gliding, creative or teleporting) finds the place
    # boxes are x1,y1,z1,x2,y2,z2
    boxes:
      - [8551, 70, 8544, 8590, 94, 8594]
      - [8590, 96, 8536, 8672, 112, 8600]

# ---- marks that lead a traveller from the Duskspire road down to the old road of Veilfall ----
markers:
""")
M=[([8354,0,8092],"A green thread on a cairn","Rangers went this way.\\nFollow the green lanterns south."),
 ([8364,0,8155],"A scratched arrow","It points south,\\naway from the dead city."),
 ([8378,0,8220],"A green lantern","Keep south.\\nThe woods remember old roads."),
 ([8394,0,8290],"A white feather","South and a little east\\nlies the old ranger road."),
 ([8413,0,8364],"The old road","Walk south along it.\\nSeek the signs where the road\\nmeets a king, a bridge, a stone.")]
for p,t,body in M: o.append('  - {x: %d, z: %d, title: "%s", text: "%s"}\n'%(p[0],p[2],t,body))
o.append("""
trail:
  place: veilfall
  # the captain's shard stand, up the stair behind the falls
  captain: [8639.5, 101, 8568.5]
  gate: [8547, 78, 8569]
  on-shard:
    - "chronicle admin shard {player} veilfall"
  hint-penalty-seconds: 60
  stairs:
    south: {foot: [8549, 79, 8722], top: [8573, 136, 8652]}
    north: {foot: [8529, 78, 8406], top: [8548, 135, 8476]}
  trailheads:
""")
for t in sp['trailheads']:
    o.append('    %s: {name: "%s", at: %s}\n'%(t['id'],t['name'],L(W(t['p']))))
o.append("  # sign spots already built in the world. at = where you stand, two blocks south of the sign itself\n  signs:\n")
for g in sp['signs']:
    o.append('    "%s": {ring: %d, sign: "%s", at: %s}\n'%(g['id'],g['ring'],g['sign'],L(W(g['p']))))
o.append("  patrols:\n")
for pt in sp['patrols']:
    o.append('    "%s":\n'%pt['name'])
    for p in pt['points']: o.append('      - %s\n'%L(W(p)))
open('res/config.yml','w').write(''.join(o))
