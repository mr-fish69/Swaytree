package swaytree.client;

/**
 * The wind acting on one tree at one moment. All movements are in blocks.
 *
 * The direction wanders, the strength rises and falls in uneven gusts, and gusts travel across the land with
 * the wind, so neighbouring trees are hit a moment apart. Each tree is also slightly stiffer or looser than the
 * next and bends at its own pace, so a forest never moves in step.
 */
final class WindState {
    /** Blocks across one patch of gusty air. */
    private static final double GUST_SIZE = 36;

    /** Direction the wind blows towards. */
    final float dirX;
    final float dirZ;
    final float trunkX;
    final float trunkZ;
    /** Multipliers for the sine and cosine parts of branch movement: along the wind, across it, and up. */
    final float alongSin;
    final float alongCos;
    final float acrossSin;
    final float acrossCos;
    final float upSin;
    final float upCos;
    final float leafAmount;
    /** Size and timing of the wave that runs up the tree. */
    final float whipAmount;
    final double whipTime;
    final float leafTime;

    /**
     * @param ticks game ticks, so the wind slows down or pauses with the game
     * @param x     tree position
     */
    WindState(double ticks, double x, double z, int height, SwaySettings.Wind wind, SwaySettings.Sway sway, float fade) {
        double t = ticks / 20.0 * wind.speed;
        long tx = (long) Math.floor(x);
        long tz = (long) Math.floor(z);
        double variation = wind.variation;
        double phase = Noise.random(tx, tz, 1) * 1000;
        // Some trees are stiffer than others, and taller trees bend more slowly.
        double stiffness = 1 + (Noise.random(tx, tz, 2) - 0.5) * 0.5 * variation;
        double pace = stiffness * Math.sqrt(10.0 / Math.max(4, height));

        double angle = Math.toRadians(wind.direction + Noise.layered(t * 0.015, 11) * 45 * variation);
        dirX = (float) Math.cos(angle);
        dirZ = (float) Math.sin(angle);

        // Gusts are patches of stronger air carried along with the wind.
        double along = x * dirX + z * dirZ;
        double across = z * dirX - x * dirZ;
        double travel = t * 1.5;
        double gust = Noise.noise3((along - travel * GUST_SIZE * 0.25) / GUST_SIZE, across / GUST_SIZE, t * 0.04);
        gust = 0.6 * gust + 0.4 * Noise.noise3((along - travel * GUST_SIZE * 0.25) / 18, across / 18 + 50, t * 0.05);
        // Calmer and windier spells lasting a minute or so.
        double spell = 0.75 + 0.25 * Noise.noise(t * 0.012, 21);
        double rise = Math.max(0, gust);
        double force = wind.strength * fade
                * Math.max(wind.minimum, spell * Math.max(0.08, 0.6 + wind.gusts * (0.9 * rise * rise + 0.25 * gust)));
        // Slow unevenness, different for every tree. Kept slow, as anything fast looks like jitter.
        double flicker = Noise.noise(t * 0.25 + phase, 31);

        double ts = t * sway.trunkSpeed * 2 * pace;
        double trunk = sway.trunkSway * 0.068 * height * force / stiffness;
        double lean = trunk * (0.55 + 0.35 * Math.sin(ts + phase) + 0.1 * flicker);
        double side = trunk * 0.3 * Noise.layered(t * sway.trunkSpeed * 0.5 * pace + phase, 41);
        trunkX = (float) (dirX * lean - dirZ * side);
        trunkZ = (float) (dirZ * lean + dirX * side);

        double tb = t * sway.branchSpeed * (0.8 + 0.4 * Noise.random(tx, tz, 3));
        double branch = sway.branchSway * 0.6 * force * (0.8 + 0.3 * flicker);
        alongSin = (float) (branch * 0.5 * Math.sin(tb * 2.1 + phase));
        alongCos = (float) (branch * 0.5 * Math.cos(tb * 2.1 + phase));
        acrossSin = (float) (branch * 0.4 * Math.sin(tb * 1.6 + phase));
        acrossCos = (float) (branch * 0.4 * Math.cos(tb * 1.6 + phase));
        upSin = (float) (branch * 0.6 * Math.sin(tb * 2.6 + phase));
        upCos = (float) (branch * 0.6 * Math.cos(tb * 2.6 + phase));

        // Leaves react most to gusts, and barely move in still air.
        leafAmount = (float) (sway.leafFlutter * 0.2 * force * (0.5 + 0.7 * rise));
        whipAmount = (float) (sway.branchSway * 0.3 * force);
        whipTime = t * sway.branchSpeed * 1.6 * pace + phase;
        // Wrapped to keep precision in long sessions. All leaf frequencies are tenths, so 20 pi is seamless.
        leafTime = (float) ((t * sway.leafSpeed * 6 + phase) % (Math.PI * 20));
    }
}
