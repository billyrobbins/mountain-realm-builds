package realm;
/**
 * The realm's hand-designed geography (v2). Pure math, thread-safe, fixed seed:
 * the same map on every server and in the preview renderer.
 * Coordinates are blocks. +X = east, +Z = south. World border +-16000: Middle-earth-style core inside +-12000, a ring of foreign lands beyond.
 */
public final class RealmMap {
  public static final int SEA = 63;
  final Noise N = new Noise(20261218L), W = new Noise(77L), R = new Noise(4242L);

  // ---------- capitals (also used by the preview) ----------
  public static final Object[][] CAPITALS = {
    {"Crossway (spawn)", -4500, -1600}, {"Hollowmere", -7800, -1800}, {"Silverhaven", -9750, -1550},
    {"Eldwood Vale", -1250, -2400}, {"Dunmarrow Hold", 0, 500}, {"Aurelwood", 2500, 1400},
    {"Ironspire", 0, 6050}, {"Deepwall", 1250, 7950}, {"Highmead", 3300, 7350},
    {"Valcrest", 7000, 8450}, {"Gloomweald", 7600, -6600}, {"Kingsfell", 8200, -9400}, {"Ashmar", 10500, 8300},
    {"Bellmarch", 8330, -8550}, {"Longwater", 8110, -7800}};

  // ---------- mountain ranges: polyline, half-width, base lift, ridge lift ----------
  static final double[] GREYSPINE = {60,-11300, -350,-8200, 300,-5600, -250,-3000, 200,-500, -300,2000, 200,3800, -150,5000};
  static final double[] NORTH_MTS = {1300,-10950, 3800,-10600, 6300,-10950};
  static final double[] WHITE_MTS = {-1700,8950, 700,8750, 2900,8950, 5100,8650, 6500,8750, 6900,8550};
  static final double[] WEATHER_HILLS = {-3250,-3100, -2950,-2000, -2650,-900};
  static final double[] TOWER_HILLS = {-9100,-2900, -8900,-1600, -9200,-300};
  // ---------- the far lands (outside +-12000) ----------
  static final double[] RIMEWALL = {-15500,-14400, -10500,-14700, -6000,-14200, -1000,-14800, 4000,-14300, 9000,-14800, 15500,-14200};   // frozen range of the far north
  static final double[] DAWN_MTS = {14300,-6800, 13700,-3500, 14400,-500, 13800,2500, 14300,4800};                                    // cherry-blossom range of the far east
  static final double[] EPHEL_SOUTH = {8700,10050, 10300,10450, 11800,10300};
  // ---------- rivers (lowland, sea level) ----------
  static final double[] GREAT_RIVER = {3700,-11900, 3900,-8000, 3700,-4000, 4100,-800, 4700,2600, 5900,5200, 7100,7300, 7850,8600, 7950,10200, 8200,11900};
  static final double[] WEST_RIVER = {-6900,-10500, -6500,-6000, -6650,-2300, -6300,600, -7300,4400, -8600,8200, -9300,11900};
  static final double[] SILVER_RIVER = {950,700, 2400,1250, 3500,1500, 4300,1300};
  static final double[] ENT_RIVER = {1600,4700, 3200,5300, 4800,5500, 6000,5300};
  static final double[] RHUN_RIVER = {8480,-7250, 8700,-7000, 9700,-5600, 10700,-3600};
  static final double[] RUNNING_RIVER = {8200,-8820, 8250,-8650, 8160,-8450, 8230,-8250, 8190,-8080};   // gate lake -> Bellmarch -> the long lake
  static final double[] VALE_STREAM = {-1250,-2150, -1350,-2900, -1900,-3300};
  static final double[] HOAR_RIVER = {-1700,-6800, -2200,-3500, -3600,1500, -4300,5800, -5200,9000, -5400,11900};

  public static double smooth(double t) { t = Math.max(0, Math.min(1, t)); return t * t * (3 - 2 * t); }
  static double dist(double x, double z, double cx, double cz) { double dx = x - cx, dz = z - cz; return Math.sqrt(dx * dx + dz * dz); }
  static double ell(double x, double z, double cx, double cz, double rx, double rz) { double a = (x - cx) / rx, b = (z - cz) / rz; return Math.sqrt(a * a + b * b); }
  static double poly(double[] P, double x, double z, double[] prog) {
    double best = 1e18, bp = 0, total = 0, acc = 0;
    for (int i = 0; i + 3 < P.length; i += 2) total += dist(P[i], P[i + 1], P[i + 2], P[i + 3]);
    for (int i = 0; i + 3 < P.length; i += 2) {
      double ax = P[i], az = P[i + 1], bx = P[i + 2], bz = P[i + 3], dx = bx - ax, dz = bz - az, L2 = dx * dx + dz * dz, L = Math.sqrt(L2);
      double t = Math.max(0, Math.min(1, ((x - ax) * dx + (z - az) * dz) / L2)), d = dist(x, z, ax + t * dx, az + t * dz);
      if (d < best) { best = d; bp = (acc + t * L) / total; }
      acc += L;
    }
    if (prog != null) prog[0] = bp;
    return best;
  }

  /** Everything known about one column. */
  public static final class Col {
    public double h;          // surface height
    public double ravine;
    public double water = SEA;// water level for this column
    public double mtn;        // mountain lift
    public double detail;     // 3D roughness amplitude (overhangs, cliffs)
    public double sea, ash, ashRing, cliffs, river, shore = -1e9;
    public boolean wet;       // river or lake bed
    public String region = "";
    public double kface;      // Kingsfell south face weight
    public boolean kplat;     // Kingsfell summit plateau
  }

  public Col col(double x, double z) {
    Col c = new Col();
    double wx = x + W.fbm(x / 1400, z / 1400, 3) * 280, wz = z + W.fbm(x / 1400 + 50, z / 1400 + 50, 3) * 280;
    double rx = x + R.fbm(x / 520, z / 520, 3) * 650, rz = z + R.fbm(x / 520 + 9, z / 520 - 9, 3) * 650;
    // rolling base land
    double base = 71 + N.fbm(x / 1300, z / 1300, 4) * 11 + N.fbm(x / 230, z / 230, 3) * 4.5 + N.fbm(x / 60, z / 60, 2) * 1.2;
    double shire = 1 - smooth((ell(rx, rz, -7700, -1800, 1900, 1500) - .8) / .4);
    double rohan = 1 - smooth((ell(rx, rz, 4200, 6500, 2600, 1500) - .8) / .4);
    double gentle = Math.max(shire, rohan);
    base = Noise.lerp(gentle * .8, base, 69 + N.fbm(x / 520, z / 520, 3) * 7 + N.fbm(x / 140, z / 140, 2) * 2.5);
    // rolling hill country over much of the land (calmer in the gentle lands)
    double hillAmt = smooth((N.fbm(x / 1700 + 71.3, z / 1700 - 12.7, 3) + .1) / .22);
    base += (hillAmt * (6 + 32 * Math.pow(N.ridged(x / 340 + .53, z / 340 + .29, 3), 1.5)) + N.fbm(x / 110 + 3.31, z / 110 + .77, 3) * 7 * (.4 + hillAmt)) * (1 - gentle * .6);
    double m = 0, det = 2.5 + 3 * hillAmt * (1 - gentle);
    // --- great ranges ---
    double d = poly(GREYSPINE, wx, wz, null), w = 1350 + N.fbm(x / 900, z / 900, 2) * 400;
    if (d < w) { double t = smooth(1 - d / w); m = Math.max(m, t * (18 + 105 * Math.pow(N.ridged(x / 620, z / 620, 4), 1.5)) * (.8 + .4 * (N.fbm(x / 800 + 5, z / 800, 2) + .5)) + t * t * (8 + 125 * Math.pow(N.ridged(x / 210 + 40, z / 210, 4), 1.9))); det = Math.max(det, 4 + 30 * t); }
    d = poly(NORTH_MTS, wx, wz, null); w = 950 + N.fbm(x / 700, z / 700, 2) * 250;
    if (d < w) { double t = smooth(1 - d / w); m = Math.max(m, t * (15 + 80 * Math.pow(N.ridged(x / 520 + 3, z / 520, 4), 1.5)) + t * t * (8 + 95 * Math.pow(N.ridged(x / 180 + 7, z / 180, 4), 1.9))); det = Math.max(det, 4 + 24 * t); }
    d = poly(WHITE_MTS, wx, wz, null); w = 1050 + N.fbm(x / 800, z / 800, 2) * 250;
    if (d < w) { double t = smooth(1 - d / w); m = Math.max(m, t * (18 + 90 * Math.pow(N.ridged(x / 540 + 9, z / 540, 4), 1.5)) + t * t * (10 + 110 * Math.pow(N.ridged(x / 190 - 20, z / 190, 4), 1.9))); det = Math.max(det, 4 + 28 * t); }
    // --- hills ---
    d = poly(WEATHER_HILLS, wx, wz, null); if (d < 520) { double t = smooth(1 - d / 520); m = Math.max(m, t * (25 + 30 * N.ridged(x / 200, z / 200, 3))); det = Math.max(det, 3 + 6 * t); }
    d = dist(x, z, -2900, -1950); if (d < 260) m = Math.max(m, Math.pow(1 - d / 260, 1.2) * 70);           // the old watch-hill
    d = poly(TOWER_HILLS, wx, wz, null); if (d < 450) m = Math.max(m, smooth(1 - d / 450) * (22 + 18 * N.ridged(x / 160, z / 160, 3)));
    d = ell(rx, rz, -5600, -500, 1000, 700); if (d < 1) m = Math.max(m, smooth(1 - d) * (12 + 16 * (N.fbm(x / 90, z / 90, 2) + .5)));       // barrow downs
    d = ell(rx, rz, -1900, -3300, 900, 800); if (d < 1) { m = Math.max(m, smooth(1 - d) * (25 + 25 * N.ridged(x / 150, z / 150, 3))); det = Math.max(det, 7); } // troll hills
    d = ell(rx, rz, -2600, -8600, 2200, 1400); if (d < 1) { m = Math.max(m, smooth(1 - d) * (30 + 45 * N.ridged(x / 260, z / 260, 4))); det = Math.max(det, 9); } // cold northern wilds
    d = ell(rx, rz, -2600, 5000, 1500, 1200); if (d < 1) m = Math.max(m, smooth(1 - d) * (20 + 25 * N.ridged(x / 220, z / 220, 3)));   // hill country west of the range
    d = ell(rx, rz, 7300, 3300, 1000, 800); if (d < 1) { m = Math.max(m, smooth(1 - d) * (25 + 30 * N.ridged(x / 110, z / 110, 3))); det = Math.max(det, 16 * smooth(1 - d)); } // rocky maze hills
    d = ell(rx, rz, 11000, -9500, 1100, 1300); if (d < 1) { m = Math.max(m, smooth(1 - d) * (40 + 50 * N.ridged(x / 240, z / 240, 4))); det = Math.max(det, 10); } // iron hills
    d = ell(rx, rz, 7000, -5000, 500, 900); if (d < 1) m = Math.max(m, smooth(1 - d) * (30 + 20 * N.ridged(x / 150, z / 150, 3)));     // dark hills inside the forest
    d = ell(rx, rz, 3000, 10400, 2200, 900); if (d < 1) m = Math.max(m, smooth(1 - d) * 18 * (N.fbm(x / 200, z / 200, 2) + .7));      // southern coastal hills
    // Kingsfell: the lone mountain. A great peak with ridged spurs; the plateau and stepped face are cut into its south side below.
    double kx = x - 8200 + W.fbm(x / 300, z / 300, 2) * 70, kz = z + 9620 + W.fbm(x / 300 + 3, z / 300, 2) * 70, kd = Math.sqrt(kx * kx + kz * kz);
    if (kd < 1400) {
      double t = 1 - kd / 1400;
      double km = 170 * Math.pow(t, 1.3) + t * (1 - t) * 4 * 38 * N.ridged(x / 170, z / 170, 3);
      km += smooth((520 - kd) / 330) * 55 * Math.pow(N.ridged(x / 85 + 11, z / 85, 3), 1.3);   // the snowy crown
      m = Math.max(m, km); det = Math.max(det, 5 + 13 * t);
    }
    // Valcrest: a great flat-topped spur at the east end of the White Mountains
    d = dist(x, z, 7000, 8450);
    if (d < 560) { m = Math.max(m, smooth((560 - d) / 240) * 70 + N.fbm(x / 40, z / 40, 2) * 2); det = Math.max(det, d > 300 ? 14 : 2); }
    // Ironspire: ring of crags around a flat circle
    d = Math.abs(dist(x, z, 0, 6050) - 440);
    if (d < 170) { m = Math.max(m, smooth(1 - d / 170) * (40 + 15 * N.ridged(x / 50, z / 50, 2))); det = Math.max(det, 10); }
    // Ashmar: ring of black mountains, ash plain, volcano, southern wall
    double er = ell(wx, wz, 10300, 8100, 1500, 2350);
    c.ash = 1 - smooth((er - .93) / .1);
    d = Math.abs(er - 1) * 1700;
    if (d < 460) {
      double ring = smooth(1 - d / 460) * (90 + 85 * N.ridged(x / 280, z / 280, 5));
      double gate = 1 - smooth((dist(x, z, 10050, 5800) - 90) / 220); ring *= 1 - .85 * gate;  // the black gate notch (north)
      double pass = 1 - smooth((dist(x, z, 8820, 8300) - 60) / 180); ring *= 1 - .7 * pass;    // the western pass
      m = Math.max(m, ring); c.ashRing = smooth(1 - d / 460); det = Math.max(det, 6 + 18 * c.ashRing);
    }
    if (c.ash > 0) { m = Math.max(m, c.ash * (10 + 10 * N.ridged(x / 90, z / 90, 3))); det = Math.max(det, 5 * c.ash); }
    d = dist(x, z, 10000, 8000);
    if (d < 1000) { double v = 22 * (1 - d / 1000) + (d < 560 ? Math.pow(1 - d / 560, 1.05) * 180 : 0) + 6 * N.ridged(x / 25, z / 25, 2); if (d < 75) v -= (75 - d) * 1.5; m = Math.max(m, v); det = Math.max(det, d < 560 ? 10 : 6); }
    d = poly(EPHEL_SOUTH, wx, wz, null); if (d < 500) m = Math.max(m, smooth(1 - d / 500) * (50 + 50 * N.ridged(x / 260, z / 260, 4)));
    // --- far lands ---
    d = poly(RIMEWALL, wx, wz, null); w = 1200 + N.fbm(x / 800, z / 800, 2) * 300;
    if (d < w) { double t = smooth(1 - d / w); m = Math.max(m, t * (20 + 95 * Math.pow(N.ridged(x / 560 + 21, z / 560, 4), 1.5)) + t * t * (10 + 120 * Math.pow(N.ridged(x / 200 + 3, z / 200, 4), 1.9))); det = Math.max(det, 4 + 26 * t); }
    d = poly(DAWN_MTS, wx, wz, null); w = 1100 + N.fbm(x / 700, z / 700, 2) * 250;
    if (d < w) { double t = smooth(1 - d / w); m = Math.max(m, t * (25 + 70 * Math.pow(N.ridged(x / 480 - 13, z / 480, 4), 1.4)) + t * t * (6 + 80 * Math.pow(N.ridged(x / 170, z / 170 + 5, 4), 1.8))); det = Math.max(det, 4 + 14 * t); }
    double gx0 = qx(x, z), gz0 = qz(x, z);
    double farS = smooth((z - Math.max(southFar(x), 11850) + 100) / 400), farE = smooth((gx0 - 12300) / 500) * smooth((gz0 - 4500) / 600);
    double mesaZone = Math.max(farS * smooth((gx0 + 4500) / 500) * (1 - smooth((gx0 - 6000) / 500)), farE);
    if (mesaZone > 0) {                                       // flat-topped mesas and plateaus, cut in 6-block steps
      double n = N.fbm(x / 650 + 31, z / 650 - 17, 3), lift = smooth((n - .05) / .12) * (28 + 22 * (N.fbm(x / 300, z / 300, 2) + .5));
      lift = Math.floor(lift / 6) * 6 + 6 * smooth((lift / 6 - Math.floor(lift / 6) - .8) / .2);
      m = Math.max(m, mesaZone * lift); det = Math.max(det, 3 + 8 * mesaZone * smooth((n - .05) / .12));
    }
    double jung = farS * (1 - smooth((gx0 + 4500) / 500));
    if (jung > 0) { m = Math.max(m, jung * (8 + 38 * Math.pow(N.ridged(x / 260 + 4, z / 260, 3), 1.3))); det = Math.max(det, 4 + 6 * jung); }
    double pale = smooth((gx0 - 12300) / 500) * (1 - smooth((gz0 + 6800) / 600));
    if (pale > 0) m = Math.max(m, pale * (10 + 18 * N.ridged(x / 200, z / 200, 3)));
    c.mtn = m;
    double h = base + m;
    if (h > 140) h = 140 + (h - 140) * .62;   // tame the giant ranges: big, not absurd
    if (h > 250) h = 250 + (h - 250) * .55;   // soft ceiling, keeps peaks under the build limit
    double dv = dist(x, z, 7000, 8450);   // Valcrest: a level crown for the white city, cliffs on its flanks
    if (dv < 430) { h = Noise.lerp(smooth((430 - dv) / 110), h, 132 + N.fbm(x / 70, z / 70, 2) * 2); if (dv < 330) det = 2; }
    // Kingsfell: summit plateau (village + keep), stepped south face, gate shelf, Bellmarch valley between the southern spurs
    double px = x + W.fbm(x / 160, z / 160, 3) * 85, pz = z + W.fbm(x / 160 + 6, z / 160, 3) * 55;
    double ke = ell(px, pz, 8200, -9330, 290, 160);
    if (ke < 1.25) { c.kplat = ke < 1; double lvl = 180 + N.fbm(x / 60, z / 60, 2) * 1.5; double hb = h;
      h = Noise.lerp(smooth((1.25 - ke) / .3), h, lvl); if (ke > 1 && pz < -9330) h = Math.max(h, hb); if (ke < 1) det = 2; }   // the mountain keeps rising behind the plateau
    double fx = Math.abs(px - 8200);
    if (pz > -9330 && fx < 650 && ke >= 1) {
      double sdist = (pz + 9330) - 160 * Math.sqrt(Math.max(0, 1 - (fx / 290) * (fx / 290)));   // blocks south of the plateau rim
      if (fx >= 290) sdist = Math.max(0, pz + 9330) + (fx - 290) * .6;
      double raw = 112 * (1 - Math.min(1, Math.max(0, sdist) / 170)), q = raw / 7, fl = Math.floor(q);
      double face = 68 + (fl + smooth((q - fl - .72) / .28)) * 7;       // 7-block terraces with steep risers
      double ws = smooth((pz + 9330) / 90) * (1 - smooth((fx - 260) / 330));
      h = Noise.lerp(ws, Math.max(h, 68), face); c.kface = ws; if (ws > .4) det = Math.min(det, 3);
    }
    double dvx = Math.abs(x - 8200 + W.fbm(x / 200, z / 200, 2) * 60 - (z > -8700 ? (z + 8700) * .05 : 0)), dvh = 170 + Math.max(0, z + 9000) * .25;
    if (z > -9080 && z < -7950) { double vm = smooth((z + 9080) / 60) * (1 - smooth((dvx - dvh) / 300)); h = Noise.lerp(vm, h, Math.min(h, 69 + N.fbm(x / 80, z / 80, 2) * 2.5)); if (vm > .6) det = Math.min(det, 3); }
    // --- hidden valleys & gorges ---
    // Eldwood Vale: a hidden valley with 50-block cliff walls inside a ring of high moors
    double ev = ell(x + W.fbm(x / 120, z / 120, 2) * 35, z + W.fbm(x / 120 + 4, z / 120, 2) * 35, -1250, -2400, 135, 240);
    if (ev < 2.6) { double moor = 112 + 14 * N.fbm(x / 90, z / 90, 3); h = Math.max(h, Noise.lerp(smooth((2.6 - ev) / 1.2), h, moor)); det = Math.max(det, 6); }
    if (ev < 1.1) { h = Noise.lerp(smooth((1.1 - ev) / .18), h, 71.5 + N.fbm(x / 45, z / 45, 2) * 2); det = Math.max(det, ev > .8 ? 22 : 2); }
    d = poly(new double[]{1150,7200, 1300,7650, 1250,8100}, x, z, null);   // Deepwall gorge cut into the White Mountains
    if (d < 120) h = Noise.lerp(smooth((120 - d) / 60), h, Math.min(h, 85 + (z - 7200) * .06));
    d = dist(x, z, 0, 6050); if (d < 300) h = Noise.lerp(smooth((300 - d) / 80), h, 72);   // Ironspire floor
    // --- ravines: long, deep, winding cuts through the wild lands (not near capitals, the gentle lands, Kingsfell or the vale) ---
    double rmask = smooth((N.fbm(x / 2500 + 5.71, z / 2500 + 9.13, 2) + .02) / .1) * (1 - gentle) * smooth((kd - 1500) / 300) * smooth((ev - 3) / 1);
    for (Object[] cap : CAPITALS) rmask *= smooth((dist(x, z, ((Number) cap[1]).doubleValue(), ((Number) cap[2]).doubleValue()) - 450) / 250);
    if (rmask > 0 && h > 66) {
      double rv = Math.abs(N.fbm(x / 1500 + 17.3, z / 1500 - 4.13, 3) + N.fbm(x / 140 + 2.2, z / 140, 2) * .01);
      double wall = 1 - smooth((rv - .0022) / .0035);            // steep sides, narrow floor
      if (wall > 0) { double floor = Math.max(28, h - (32 + 28 * (N.fbm(x / 400, z / 400 + 3.3, 2) + .5)));
        h = Noise.lerp(wall * rmask, h, floor); c.ravine = wall * rmask; det = Math.max(det, 3 + 8 * wall * rmask); }
    }
    // --- rivers ---
    double[] pr = new double[1];
    d = poly(GREAT_RIVER, wx, wz, pr); h = carve(c, h, d, 26 + 52 * pr[0], 380);
    d = poly(WEST_RIVER, wx, wz, pr);  h = carve(c, h, d, 14 + 26 * pr[0], 220);
    d = poly(HOAR_RIVER, wx, wz, pr);  h = carve(c, h, d, 10 + 18 * pr[0], 160);
    d = poly(VALE_STREAM, x + W.fbm(x / 60, z / 60, 2) * 22, z, pr); if (d < 5 && ell(x, z, -1250, -2400, 135, 240) < 1.05) { h = Math.min(h, 67); c.water = 69; c.wet = true; }
    d = poly(SILVER_RIVER, wx, wz, pr); h = carve(c, h, d, 9 + 8 * pr[0], 120);
    d = poly(ENT_RIVER, wx, wz, pr);   h = carve(c, h, d, 10 + 10 * pr[0], 150);
    d = poly(RHUN_RIVER, wx, wz, pr);  h = carve(c, h, d, 14 + 10 * pr[0], 160);
    d = poly(RUNNING_RIVER, x + W.fbm(x / 70, z / 70, 2) * 25, z, null);   // the river out of the mountain gate
    if (d < 40 && z > -8900) { h = Noise.lerp(smooth(1 - (d - 8) / 32), h, Math.min(h, 66)); if (d < 8) { h = Math.min(h, 62.5 - 4 * Math.sqrt(1 - d / 8)); c.wet = true; c.river = 1; } }
    // --- lakes ---
    h = lake(c, h, ell(x, z, 8200, -8880, 190, 75), 63, 52);             // gate lake in front of Kingsfell
    h = lake(c, h, ell(wx, wz, 8200, -7350, 300, 800), 63, 48);          // the long lake
    double lt = dist(x, z, 8110, -7800);                                  // Longwater: shallow water for a town on stilts
    if (lt < 170 && c.wet) h = Noise.lerp(smooth((170 - lt) / 50), h, 59 + N.fbm(x / 30, z / 30, 2));
    h = lake(c, h, ell(wx, wz, 11000, -2100, 900, 1300), 63, 40);         // inland eastern sea
    h = lake(c, h, ell(x, z, 8500, 5300, 650, 420), 63, 61);              // dead marshes: shallow
    double mir = ell(x, z, 950, 650, 110, 160);                           // mirror lake high in the range
    if (mir < 1.5 && h > 100) { double lvl = 118; det = Math.min(det, 2); h = Noise.lerp(smooth((1.5 - mir) / .5), h, Math.max(lvl + 3, Math.min(h, lvl + 14))); if (mir >= 1) h = Math.max(h, lvl + 2); if (mir < 1) { h = Math.min(h, lvl - 8 + 8 * mir); c.water = lvl; c.wet = true; } }
    // --- seas ---
    double west = -11050 + N.fbm(.37, z / 1600, 3) * 1100;
    double south = 11300 + N.fbm(x / 1600, 3.41, 3) * 800;
    double sf = Math.max(southFar(x), south + 320);
    double s = Math.max(west - x, Math.min(z - south, sf - z));   // the southern sea is a strait; the far south lies beyond it
    s = Math.max(s, (1 - ell(x + W.fbm(x / 160, z / 160, 3) * 90, z + W.fbm(x / 160 + 7, z / 160, 3) * 90, -11000, -1600, 1250, 230)) * 400);   // the long firth at Silverhaven
    s = Math.max(s, (1 - ell(wx, wz, -7200, -12100, 1900, 900)) * 500);  // frozen northern bay
    s = Math.max(s, (1 - ell(wx, wz, 3500, 11700, 1800, 700)) * 500);    // southern bay
    double cl = Math.max(1 - smooth((dist(x, z, -10100, -1550) - 700) / 600), (z > 9800 && x > 4500 && x < 7600) ? .4 : 0);
    c.cliffs = cl;
    c.shore = s;
    if (s > -180) {
      if (s < 0) { h = Noise.lerp(smooth((s + 180) / 180) * (1 - cl), h, 64.5); }
      else { c.sea = Math.min(1, s / 600); double floor = 30 + N.fbm(x / 300, z / 300, 2) * 7 + 18 * (1 - smooth(s / 700));
        h = Noise.lerp(smooth(s / (cl > .3 ? 25 : 450)), Math.min(h, cl > .3 ? 60 : 63.5), floor); if (cl > .3) det = Math.max(det, 14 * cl); }
    }
    // the far western isles: the great Elder Isle, scattered isles, a mushroom isle
    if (x < -11600) {
      double ie = 1.7 * (1 - ell(x + W.fbm(x / 400, z / 400, 3) * 260, z + W.fbm(x / 400 + 8, z / 400, 3) * 260, -14000, -1500, 1700, 3400));
      double in = smooth((N.fbm(x / 1100 - 40, z / 1100 + 70, 3) + .1) / .18) * smooth((-11800 - x) / 400);
      double im = 1.5 * (1 - ell(x + W.fbm(x / 150, z / 150, 2) * 80, z, -12900, 6800, 460, 360));
      double I = Math.min(1, Math.max(ie, Math.max(in * .85, im)));
      if (I > 0) { double tgt = 34 + 70 * I + I * I * (ie > .3 ? 95 * Math.pow(N.ridged(x / 260 + 2, z / 260, 4), 1.3) : 14 * N.fbm(x / 120, z / 120, 2) + 6);
        if (tgt > h) { h = tgt; if (h >= SEA) c.sea = 0; det = Math.max(det, 3 + (h > 72 ? 8 * I : 1)); } }
      if (im > 0) c.region = "mushroom";
    }
    c.h = h; c.detail = det;
    // --- regions (warped borders) ---
    double gx = qx(x, z), gz = qz(x, z);
    if ("mushroom".equals(c.region)) { }
    else if (x < -11600 && gz > -9000) c.region = gz > 5500 ? "isles_s" : "isles";
    else if (z > sf - 150) c.region = gx < -4500 ? "jungle" : (gx < 6000 ? "sunreach" : "emberveld");
    else if (gx > 12500 && gz < -6800) c.region = "palewood";
    else if (gx > 12500 && gz < 4800) c.region = "dawn";
    else if (gx > 12500) c.region = "emberveld";
    else if (c.ash > .5) c.region = "ash";
    else if (c.kplat) c.region = "kfplat";
    else if (c.kface > .3 && h > 72) c.region = "kfface";
    else if (kd < 1400 && h > 95) c.region = "kingsfell";
    else if (z > -9100 && rz < -7900 && dvx < dvh + 230) c.region = "dale";
    else if (ell(rx, rz, 8200, -7350, 700, 1100) < 1) c.region = "lakeshore";
    else if (ell(rx, rz, 6900, -5300, 1900, 3400) < 1) c.region = "gloom";
    else if (ell(rx, rz, 2500, 1400, 1150, 1000) < 1) c.region = "gold";
    else if (ell(rx, rz, 1500, 4300, 1000, 900) < 1) c.region = "ancient";
    else if (ell(rx, rz, -5800, -1700, 800, 650) < 1) c.region = "oldforest";
    else if (ell(rx, rz, -3950, -2300, 420, 380) < 1) c.region = "chet";
    else if (ell(rx, rz, -3350, -1600, 500, 350) < 1) c.region = "midge";
    else if (ell(x, z, 8500, 5300, 900, 650) < 1) c.region = "marsh";
    else if (ell(rx, rz, -4100, 7300, 800, 600) < 1) c.region = "fen";
    else if (dist(rx, rz, -1250, -2400) < 650) c.region = "vale";
    else if (gz > 10500 && gx > 8200) c.region = "desert";
    else if (gx > 7800 && gx < 9200 && gz > 7600 && gz < 10300) c.region = "garden";
    else if (ell(rx, rz, 7300, 1500, 1200, 2600) < 1 && x > 5000) c.region = "brown";
    else if (gx > 9500 && gz > -6000 && gz < 4500) c.region = "east";
    else if (shire > .3) c.region = "shire";
    else if (rohan > .3) c.region = "plains";
    else if (gz > 8800 && gx > -2000 && gx < 8000) c.region = "south";
    else if (ell(rx, rz, -1300, -9300, 3300, 2000) < 1) c.region = "wild";
    else if (gx < -6500 && gz > 2500) c.region = "westlow";
    return c;
  }

  public double southFar(double x) { return Math.min(12900, 11950 + N.fbm(x / 3000, 41.37, 2) * 1000 + N.fbm(x / 800, 17.71, 2) * 250); }
  double qx(double x, double z) { return x + W.fbm(x / 1100 + 70, z / 1100, 3) * 2400 + R.fbm(x / 300, z / 300, 2) * 450; }
  double qz(double x, double z) { return z + W.fbm(x / 1100, z / 1100 - 70, 3) * 2400 + R.fbm(x / 300 + 5, z / 300, 2) * 450; }

  double carve(Col c, double h, double d, double rw, double valley) {
    if (d < rw + valley && c.mtn < 45) {
      double t = smooth(1 - (d - rw) / valley);
      h = Noise.lerp(t * .9 * (1 - c.mtn / 45), h, Math.min(h, 66));
      if (d < rw + 5) h = Math.min(h, 64);
      if (d < rw) { h = Math.min(h, 62.5 - 8 * Math.sqrt(1 - d / rw)); c.wet = true; c.river = 1; }
    }
    return h;
  }
  double lake(Col c, double h, double e, double level, double depth) {
    if (e < 1.35) { h = Noise.lerp(smooth((1.35 - e) / .35), h, Math.min(h, level + 1.5)); if (e < 1) { h = Math.min(h, level - (level - depth) * Math.sqrt(1 - e)); c.wet = true; c.water = level; } }
    return h;
  }

  /** Surface biome name (matches org.bukkit.block.Biome constant names). */
  public String biome(double x, double z, Col c) {
    double h = c.h, v = N.fbm(x / 520 + 300, z / 520 - 200, 3), u = N.fbm(x / 260 - 90, z / 260 + 40, 2);
    boolean frozen = z < -9600 + N.fbm(x / 1100, 7.37, 3) * 1500, cold = z < -7600 + N.fbm(x / 1100, 9.53, 3) * 1500;
    if (c.sea > 0 && h < SEA) { if (frozen) return h < 44 ? "DEEP_FROZEN_OCEAN" : "FROZEN_OCEAN"; if (cold) return h < 44 ? "DEEP_COLD_OCEAN" : "COLD_OCEAN"; double oz = qz(x, z); if (oz > 11900 || (qx(x, z) < -11600 && oz > 5500)) return h < 44 ? "DEEP_LUKEWARM_OCEAN" : "WARM_OCEAN"; if (oz > 9500 || qx(x, z) < -11600 && oz > 0) return h < 44 ? "DEEP_LUKEWARM_OCEAN" : "LUKEWARM_OCEAN"; return h < 44 ? "DEEP_OCEAN" : "OCEAN"; }
    if (c.wet && h < c.water) { if ("marsh".equals(c.region)) return "SWAMP"; if ("dale".equals(c.region) || "lakeshore".equals(c.region)) return "RIVER"; return frozen || cold && c.river == 0 ? "FROZEN_RIVER" : "RIVER"; }
    switch (c.region) {
      case "mushroom": if (h >= SEA) return "MUSHROOM_FIELDS"; break;
      case "isles": if (!frozen && h > 67) return h > 175 ? "STONY_PEAKS" : (h > 105 || u > .25 ? "CHERRY_GROVE" : (v > .1 ? "FLOWER_FOREST" : "MEADOW")); break;
      case "isles_s": if (h > 66) return u > .2 ? "JUNGLE" : (v > 0 ? "SPARSE_JUNGLE" : "FLOWER_FOREST"); if (h >= 62) return "MANGROVE_SWAMP"; break;
      case "jungle": if (h < 69) return "MANGROVE_SWAMP"; return h > 140 ? "STONY_PEAKS" : (u > .25 ? "BAMBOO_JUNGLE" : (v > -.05 ? "JUNGLE" : "SPARSE_JUNGLE"));
      case "sunreach": return h > 92 ? (u > -.1 ? "WOODED_BADLANDS" : "ERODED_BADLANDS") : (v > .12 ? (u > .2 ? "ERODED_BADLANDS" : "BADLANDS") : "DESERT");
      case "emberveld": if (h < 66 && nearSea(x, z)) return "BEACH"; return h > 92 ? "SAVANNA_PLATEAU" : (v > .35 ? "BAMBOO_JUNGLE" : (u > .3 ? "WINDSWEPT_SAVANNA" : "SAVANNA"));
      case "palewood": if (h < 130) return u > .1 ? "PALE_GARDEN" : (v > 0 ? "DARK_FOREST" : "OLD_GROWTH_SPRUCE_TAIGA"); break;
      case "dawn": if (h > 175) return u > 0 ? "STONY_PEAKS" : "JAGGED_PEAKS"; if (h > 92) return u > -.3 ? "CHERRY_GROVE" : "MEADOW"; return v > .2 ? "CHERRY_GROVE" : (u > .25 ? "FLOWER_FOREST" : (u < -.3 ? "SUNFLOWER_PLAINS" : "MEADOW"));
      case "kfplat": return "MEADOW";
      case "kfface": return h > 205 ? "JAGGED_PEAKS" : (u > .3 ? "STONY_PEAKS" : "MEADOW");
      case "kingsfell": return h > 190 ? "FROZEN_PEAKS" : (h > 150 ? (u > 0 ? "STONY_PEAKS" : "SNOWY_SLOPES") : (v > .1 ? "OLD_GROWTH_SPRUCE_TAIGA" : "WINDSWEPT_HILLS"));
      case "dale": return v > .25 ? "FLOWER_FOREST" : (u > .2 ? "MEADOW" : "PLAINS");
      case "lakeshore": return v > .15 ? "TAIGA" : (u > .25 ? "BIRCH_FOREST" : "PLAINS");
      default:
    }
    if ("ash".equals(c.region) || c.ashRing > .35) return c.ashRing > .35 && h > 150 ? "STONY_PEAKS" : "BADLANDS";
    if (h <= 67 && c.sea == 0 && c.mtn < 6 && nearSea(x, z)) return c.cliffs > .3 ? (c.shore > -45 ? "STONY_SHORE" : "MEADOW") : (frozen ? "SNOWY_BEACH" : "BEACH");
    if (h > 200) return z < -1500 || frozen ? "FROZEN_PEAKS" : "JAGGED_PEAKS";
    if (h > 165) return frozen || z < -4000 ? "FROZEN_PEAKS" : (u > .15 ? "STONY_PEAKS" : "JAGGED_PEAKS");
    if (h > 135) return frozen || cold ? "SNOWY_SLOPES" : (u > 0 ? "STONY_PEAKS" : "SNOWY_SLOPES");
    if (c.mtn > 35 && h > 112) return cold ? "GROVE" : (u > .2 ? "WINDSWEPT_GRAVELLY_HILLS" : (u < -.2 ? "WINDSWEPT_FOREST" : "WINDSWEPT_HILLS"));
    if (c.mtn > 20 && h > 95 && !"vale".equals(c.region)) return cold ? "GROVE" : (v > .2 ? "TAIGA" : "MEADOW");
    if (frozen) return u > (z < -12400 ? .1 : .35) ? "ICE_SPIKES" : (v > .05 ? "SNOWY_TAIGA" : "SNOWY_PLAINS");
    switch (c.region) {
      case "gloom": return u > .35 ? "OLD_GROWTH_SPRUCE_TAIGA" : "DARK_FOREST";
      case "gold": return v > .3 ? "BIRCH_FOREST" : "OLD_GROWTH_BIRCH_FOREST";
      case "ancient": return u > .2 ? "DARK_FOREST" : "OLD_GROWTH_SPRUCE_TAIGA";
      case "oldforest": return "DARK_FOREST";
      case "chet": return "FOREST";
      case "midge": case "fen": return "SWAMP";
      case "marsh": return "SWAMP";
      case "vale": return u > .25 ? "BIRCH_FOREST" : (h < 82 ? "FOREST" : "MEADOW");
      case "desert": return u > .3 ? "BADLANDS" : "DESERT";
      case "garden": return u > .1 ? "FLOWER_FOREST" : "FOREST";
      case "brown": return u > .2 ? "WINDSWEPT_SAVANNA" : "SAVANNA";
      case "east": return v > .25 ? "SAVANNA" : "PLAINS";
      case "shire": return v > .3 ? "FLOWER_FOREST" : (u < -.25 ? "SUNFLOWER_PLAINS" : (u > .3 ? "FOREST" : "PLAINS"));
      case "plains": return v > .45 ? "FOREST" : (u > .35 ? "SUNFLOWER_PLAINS" : "PLAINS");
      case "south": return v > .2 ? "FOREST" : (u > .3 ? "FLOWER_FOREST" : (u < -.35 ? "SAVANNA" : "PLAINS"));
      case "wild": return v > 0 ? (cold ? "SNOWY_TAIGA" : "TAIGA") : (u > .2 ? "WINDSWEPT_HILLS" : "PLAINS");
      case "westlow": return u > .3 ? "SWAMP" : (v > .2 ? "FOREST" : "PLAINS");
      default:
    }
    if (cold) return v > -.05 ? "TAIGA" : (u > .3 ? "OLD_GROWTH_PINE_TAIGA" : "PLAINS");
    if (v > .28) return u > .25 ? "DARK_FOREST" : "FOREST";
    if (v > .12) return "BIRCH_FOREST";
    if (v < -.3) return u > .2 ? "MEADOW" : "PLAINS";
    return u > .38 ? "FLOWER_FOREST" : "PLAINS";
  }
  boolean nearSea(double x, double z) {
    double west = -11050 + N.fbm(.37, z / 1600, 3) * 1100, south = 11300 + N.fbm(x / 1600, 3.41, 3) * 800;
    return Math.max(west - x, Math.min(z - south, Math.max(southFar(x), south + 320) - z)) > -220 || ell(x, z, -11000, -1600, 1350, 330) < 1 || ell(x, z, -7200, -12100, 2800, 1500) < 1 || ell(x, z, 3500, 11900, 3200, 1500) < 1;
  }

  /** Underground biome: lush caves under the gentle green lands, dripstone under hills, the deep dark under the great range. */
  public String caveBiome(double x, double y, double z, Col c, String surface) {
    if (y > c.h - 28) return surface;
    if (y < -8 && c.mtn > 90 && Math.abs(x) < 900) return "DEEP_DARK";
    double n = N.fbm(x / 420 + 77, z / 420 - 33, 2);
    if (("shire".equals(c.region) || "gold".equals(c.region) || "vale".equals(c.region) || "garden".equals(c.region)) && n > -.1) return "LUSH_CAVES";
    if (n > .3 || ("ash".equals(c.region))) return "DRIPSTONE_CAVES";
    if (n < -.35 && y < 30) return "LUSH_CAVES";
    return surface;
  }
}
