package realm;
import java.awt.image.BufferedImage; import javax.imageio.ImageIO; import java.io.File; import java.util.*;
public class Preview {
  static int rgb(int r, int g, int b) { return (Math.max(0, Math.min(255, r)) << 16) | (Math.max(0, Math.min(255, g)) << 8) | Math.max(0, Math.min(255, b)); }
  static final Map<String, int[]> COL = new HashMap<>();
  static { String[] k = {"DEEP_OCEAN","OCEAN","COLD_OCEAN","RIVER","FROZEN_RIVER","BEACH","STONY_SHORE","PLAINS","SUNFLOWER_PLAINS","FOREST","BIRCH_FOREST","OLD_GROWTH_BIRCH_FOREST","DARK_FOREST","FLOWER_FOREST","MEADOW","TAIGA","SNOWY_TAIGA","SNOWY_PLAINS","GROVE","SNOWY_SLOPES","JAGGED_PEAKS","FROZEN_PEAKS","STONY_PEAKS","WINDSWEPT_HILLS","SAVANNA","SWAMP","BADLANDS","OLD_GROWTH_SPRUCE_TAIGA"};
    int[][] v = {{20,50,110},{35,85,160},{50,100,165},{60,120,200},{150,190,220},{225,210,150},{130,130,125},{125,170,80},{150,185,70},{70,125,55},{110,150,70},{95,140,60},{35,75,40},{140,160,90},{110,165,95},{60,105,80},{170,200,190},{225,235,240},{150,180,170},{235,240,245},{190,190,195},{245,248,250},{140,140,140},{110,120,100},{175,165,80},{70,95,60},{90,60,60},{45,90,70}};
    for (int i = 0; i < k.length; i++) COL.put(k[i], v[i]);
    String[] k2 = {"DEEP_FROZEN_OCEAN","FROZEN_OCEAN","DEEP_COLD_OCEAN","LUKEWARM_OCEAN","DEEP_LUKEWARM_OCEAN","SNOWY_BEACH","ICE_SPIKES","DESERT","WINDSWEPT_SAVANNA","WINDSWEPT_FOREST","WINDSWEPT_GRAVELLY_HILLS","OLD_GROWTH_PINE_TAIGA","LUSH_CAVES","DRIPSTONE_CAVES","DEEP_DARK"};
    int[][] v2 = {{90,110,150},{120,150,190},{40,80,140},{40,110,170},{30,80,140},{230,230,220},{200,225,240},{220,205,140},{150,140,80},{70,105,75},{130,130,125},{55,95,70},{0,0,0},{0,0,0},{0,0,0}};
    for (int i = 0; i < k2.length; i++) COL.put(k2[i], v2[i]);
    COL.put("BAMBOO_JUNGLE", new int[]{80,160,40});
    COL.put("CHERRY_GROVE", new int[]{240,170,200});
    COL.put("ERODED_BADLANDS", new int[]{200,95,50});
    COL.put("JUNGLE", new int[]{40,130,30});
    COL.put("MANGROVE_SWAMP", new int[]{70,110,50});
    COL.put("MUSHROOM_FIELDS", new int[]{160,120,160});
    COL.put("PALE_GARDEN", new int[]{190,195,185});
    COL.put("SAVANNA_PLATEAU", new int[]{165,150,75});
    COL.put("SPARSE_JUNGLE", new int[]{90,150,50});
    COL.put("WARM_OCEAN", new int[]{40,150,190});
    COL.put("WOODED_BADLANDS", new int[]{150,110,60});
  }
  public static void main(String[] a) throws Exception {
    RealmMap M = new RealmMap(); int S = Integer.parseInt(a.length > 1 ? a[1] : "1200"); double half = 12000, step = 2 * half / S;
    double cx0 = a.length > 3 ? Double.parseDouble(a[2]) : 0, cz0 = a.length > 3 ? Double.parseDouble(a[3]) : 0, span = a.length > 4 ? Double.parseDouble(a[4]) : 32000; step = span / S;
    double[][] H = new double[S + 2][S + 2]; String[][] B = new String[S][S];
    for (int j = 0; j < S + 2; j++) for (int i = 0; i < S + 2; i++) { double x = cx0 - span / 2 + (i - 1 + .5) * step, z = cz0 - span / 2 + (j - 1 + .5) * step; RealmMap.Col c = M.col(x, z); H[j][i] = c.h; if (i >= 1 && j >= 1 && i <= S && j <= S) B[j - 1][i - 1] = M.biome(x, z, c); }
    BufferedImage img = new BufferedImage(S, S, BufferedImage.TYPE_INT_RGB);
    for (int j = 0; j < S; j++) for (int i = 0; i < S; i++) {
      int[] c = COL.getOrDefault(B[j][i], new int[]{255, 0, 255}); double h = H[j + 1][i + 1];
      double dx = H[j + 1][i + 2] - H[j + 1][i], dz = H[j + 2][i + 1] - H[j][i + 1];
      double sh = 1 + Math.max(-.5, Math.min(.5, (-dx * .7 - dz * .7) / (step / 20 + 3) * .35));
      if (h >= 64) sh *= .9 + Math.min(.25, (h - 64) / 500);
      img.setRGB(i, j, rgb((int) (c[0] * sh), (int) (c[1] * sh), (int) (c[2] * sh)));
    }
    Object[][] caps = RealmMap.CAPITALS;
    java.awt.Graphics2D g = img.createGraphics(); g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON); g.setFont(new java.awt.Font("SansSerif", java.awt.Font.BOLD, S / 70 + 8));
    java.util.List<java.awt.Rectangle> placed = new java.util.ArrayList<>();
    for (Object[] c : caps) { int px = (int) ((((Integer) c[1]) - (cx0 - span / 2)) / step), pz = (int) ((((Integer) c[2]) - (cz0 - span / 2)) / step); if (px < 0 || pz < 0 || px >= S || pz >= S) continue; int r = S / 150 + 3;
      g.setColor(java.awt.Color.BLACK); g.fillOval(px - r - 1, pz - r - 1, 2 * r + 2, 2 * r + 2); g.setColor(java.awt.Color.WHITE); g.fillOval(px - r, pz - r, 2 * r, 2 * r); int dotZ = pz;
      String n = (String) c[0]; g.setColor(java.awt.Color.BLACK); int tw = g.getFontMetrics().stringWidth(n), tx = px + r + 2 + tw > S - 4 ? px - r - 2 - tw : px + r + 2; int fh = g.getFontMetrics().getHeight(); java.awt.Rectangle rr = new java.awt.Rectangle(tx, pz + 4 - fh, tw, fh); for (int tries = 0; tries < 4 && placed.stream().anyMatch(q -> q.intersects(rr)); tries++) rr.y += (tries % 2 == 0 ? -1 : 1) * fh * (tries + 1); placed.add(rr); pz = rr.y + fh - 4; g.drawString(n, tx + 1, pz + 5); g.drawString(n, tx - 1, pz + 3); g.setColor(java.awt.Color.WHITE); g.drawString(n, tx, pz + 4); }
    g.dispose(); ImageIO.write(img, "png", new File(a[0])); System.out.println("wrote " + a[0]);
  }
}
