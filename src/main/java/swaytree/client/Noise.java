package swaytree.client;

/** Smooth random values that are always the same for the same input, so the wind can be slowed with the game. */
final class Noise {
    private Noise() {}

    /** 0 to 1. */
    private static double hash(long n) {
        n = (n ^ (n >>> 33)) * 0xFF51AFD7ED558CCDL;
        n = (n ^ (n >>> 33)) * 0xC4CEB9FE1A85EC53L;
        n ^= n >>> 33;
        return (n >>> 11) * 0x1.0p-53;
    }

    private static double hash(long x, long y, long z) {
        return hash(x * 0x9E3779B97F4A7C15L + y * 0xC2B2AE3D27D4EB4FL + z * 0x165667B19E3779F9L);
    }

    /** A random number from 0 to 1 that belongs to one position. */
    static double random(long x, long z, long salt) {
        return hash(x, z, salt + 7);
    }

    private static double fade(double f) {
        return f * f * f * (f * (f * 6 - 15) + 10);
    }

    /** -1 to 1, changing smoothly. */
    static double noise(double x, long salt) {
        long i = (long) Math.floor(x);
        double u = fade(x - i);
        double a = hash(i, salt, 0);
        double b = hash(i + 1, salt, 0);
        return (a + (b - a) * u) * 2 - 1;
    }

    /** Several layers of noise, for movement that is uneven at every scale. */
    static double layered(double x, long salt) {
        return 0.55 * noise(x, salt) + 0.3 * noise(x * 2.13 + 17.1, salt + 1) + 0.15 * noise(x * 4.71 + 33.7, salt + 2);
    }

    /** -1 to 1 across space and time, for gusts that roll across a forest. */
    static double noise3(double x, double y, double z) {
        long i = (long) Math.floor(x);
        long j = (long) Math.floor(y);
        long k = (long) Math.floor(z);
        double u = fade(x - i);
        double v = fade(y - j);
        double w = fade(z - k);
        double x00 = lerp(u, hash(i, j, k), hash(i + 1, j, k));
        double x10 = lerp(u, hash(i, j + 1, k), hash(i + 1, j + 1, k));
        double x01 = lerp(u, hash(i, j, k + 1), hash(i + 1, j, k + 1));
        double x11 = lerp(u, hash(i, j + 1, k + 1), hash(i + 1, j + 1, k + 1));
        return lerp(w, lerp(v, x00, x10), lerp(v, x01, x11)) * 2 - 1;
    }

    private static double lerp(double t, double a, double b) {
        return a + (b - a) * t;
    }
}
