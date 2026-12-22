import java.util.*; import java.nio.file.*; import java.util.regex.*; import rangertrail.Routes; import rangertrail.Routes.*;
public class RouteTest {
  public static void main(String[] a) throws Exception {
    List<Sign> S=new ArrayList<>(); Map<String,Pt> H=new LinkedHashMap<>();
    for(String l:Files.readAllLines(Path.of("res/config.yml"))){
      Matcher m=Pattern.compile("\"(\\w+)\": \\{ring: (\\d), sign: \"(.*)\", at: \\[(\\d+), (\\d+), (\\d+)\\]").matcher(l);
      if(m.find()) S.add(new Sign(m.group(1),Integer.parseInt(m.group(2)),m.group(3),new Pt(+Integer.parseInt(m.group(4)),Integer.parseInt(m.group(5)),Integer.parseInt(m.group(6)))));
      Matcher h=Pattern.compile("^    ([A-D]): .*at: \\[(\\d+), (\\d+), (\\d+)\\]").matcher(l);
      if(h.find()) H.put(h.group(1),new Pt(Integer.parseInt(h.group(2)),Integer.parseInt(h.group(3)),Integer.parseInt(h.group(4))));
    }
    Random r=new Random(1); Map<String,Set<String>> seen=new TreeMap<>(); int bad=0; double max=0;
    for(int i=0;i<4000;i++) for(var e:H.entrySet()){
      List<String> x= e.getKey().equals("D")? Routes.fromFord(S,i%2==0,i%2==0?new Pt(8549,79,8722):new Pt(8529,78,8406),r):Routes.fromRoad(S,e.getValue(),r);
      if(x.size()!=(e.getKey().equals("D")?5:4)||new HashSet<>(x).size()!=x.size()) bad++;
      seen.computeIfAbsent(e.getKey(),k->new HashSet<>()).add(String.join(">",x));
      Pt p=e.getValue(); for(int k=0;k<x.size();k++){ String id=x.get(k); Pt q=S.stream().filter(s->s.id().equals(id)).findFirst().get().at(); if(!(e.getKey().equals("D")&&k==2)) max=Math.max(max,p.flat(q)); p=q; }
    }
    System.out.println("signs="+S.size()+" heads="+H.size()+" bad="+bad+" longestLeg="+Math.round(max));
    seen.forEach((k,v)->System.out.println(k+" distinct routes="+v.size()+" e.g. "+v.iterator().next()));
    System.out.println(Routes.direction(new Pt(0,0,0),new Pt(0,0,-9))+" "+Routes.direction(new Pt(0,0,0),new Pt(9,0,0))+" "+Routes.direction(new Pt(0,0,0),new Pt(-9,0,9)));
  }
}
