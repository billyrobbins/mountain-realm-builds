package realm;
/** Seeded 2D gradient noise (fixed seed so the map is the same on every server). */
public final class Noise {
  private final int[] p = new int[512];
  public Noise(long seed) {
    int[] q = new int[256]; for (int i = 0; i < 256; i++) q[i] = i;
    java.util.Random r = new java.util.Random(seed);
    for (int i = 255; i > 0; i--) { int j = r.nextInt(i + 1); int t = q[i]; q[i] = q[j]; q[j] = t; }
    for (int i = 0; i < 512; i++) p[i] = q[i & 255];
  }
  private static double fade(double t) { return t * t * t * (t * (t * 6 - 15) + 10); }
  private static double grad(int h, double x, double z) {
    switch (h & 7) { case 0: return x + z; case 1: return -x + z; case 2: return x - z; case 3: return -x - z;
      case 4: return x; case 5: return -x; case 6: return z; default: return -z; }
  }
  /** about -1..1 */
  public double n(double x, double z) {
    int X = (int) Math.floor(x), Z = (int) Math.floor(z); double xf = x - X, zf = z - Z; X &= 255; Z &= 255;
    double u = fade(xf), v = fade(zf);
    int aa = p[p[X] + Z], ab = p[p[X] + Z + 1], ba = p[p[X + 1] + Z], bb = p[p[X + 1] + Z + 1];
    double x1 = lerp(u, grad(aa, xf, zf), grad(ba, xf - 1, zf)), x2 = lerp(u, grad(ab, xf, zf - 1), grad(bb, xf - 1, zf - 1));
    return lerp(v, x1, x2);
  }
  public double fbm(double x, double z, int oct) {
    double s = 0, a = 1, f = 1, t = 0;
    for (int i = 0; i < oct; i++) { s += a * n(x * f + i * 31.7, z * f - i * 17.3); t += a; a *= .5; f *= 2; }
    return s / t;
  }
  /** 0..1, sharp ridges */
  public double ridged(double x, double z, int oct) {
    double s = 0, a = 1, f = 1, t = 0;
    for (int i = 0; i < oct; i++) { double v = 1 - Math.abs(n(x * f + 91.1 * i, z * f + 53.9 * i)); s += a * v * v; t += a; a *= .5; f *= 2.1; }
    return s / t;
  }
  static double lerp(double t, double a, double b) { return a + t * (b - a); }

  private static double grad3(int h, double x, double y, double z) {
    int k = h & 15; double u = k < 8 ? x : y, v = k < 4 ? y : (k == 12 || k == 14 ? x : z);
    return ((k & 1) == 0 ? u : -u) + ((k & 2) == 0 ? v : -v);
  }
  public double n3(double x, double y, double z) {
    int X = (int) Math.floor(x), Y = (int) Math.floor(y), Z = (int) Math.floor(z);
    x -= X; y -= Y; z -= Z; X &= 255; Y &= 255; Z &= 255;
    double u = fade(x), v = fade(y), w = fade(z);
    int A = p[X] + Y, AA = p[A] + Z, AB = p[A + 1] + Z, B = p[X + 1] + Y, BA = p[B] + Z, BB = p[B + 1] + Z;
    return lerp(w, lerp(v, lerp(u, grad3(p[AA], x, y, z), grad3(p[BA], x - 1, y, z)), lerp(u, grad3(p[AB], x, y - 1, z), grad3(p[BB], x - 1, y - 1, z))),
      lerp(v, lerp(u, grad3(p[AA + 1], x, y, z - 1), grad3(p[BA + 1], x - 1, y, z - 1)), lerp(u, grad3(p[AB + 1], x, y - 1, z - 1), grad3(p[BB + 1], x - 1, y - 1, z - 1))));
  }
  public double fbm3(double x, double y, double z, int oct) {
    double s = 0, a = 1, f = 1, t = 0;
    for (int i = 0; i < oct; i++) { s += a * n3(x * f + i * 13.1, y * f, z * f - i * 7.7); t += a; a *= .5; f *= 2; }
    return s / t;
  }
}
