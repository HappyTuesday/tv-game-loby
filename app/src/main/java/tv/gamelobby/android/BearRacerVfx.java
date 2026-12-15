package tv.gamelobby.android;

import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Authoritative-event-driven 3D VFX pool following gamefx-atlas patterns:
 * zero per-frame heap allocation, deterministic seeded bursts, strict capacity caps,
 * and unified cleanup on reset/pause/level-switch.
 *
 * Covers:
 * - FX-007 Surface-driven rear tire dust/spray
 * - FX-003 Boost dual wingtip continuous ribbons
 * - FX-011 Honey pickup converging gold sparks
 * - FX-001/005 Crash layered impact flash + seeded debris + smoke
 * - FX-010 Boost energy full-charge pulse ring
 * - FX-006 Crosswind directional wind streaks & checkpoint ground sweep
 */
final class BearRacerVfx {
    private static final int MAX_PARTICLES = 96;
    private static final int MAX_TRAIL = 18;
    private static final int MAX_WIND = 16;
    private static final int MAX_TRIS = MAX_PARTICLES * 2 + MAX_TRAIL * 4 + MAX_WIND * 2 + 24;
    private static final int FLOATS = BearRacerMesh.FLOATS_UV;
    private static final int MAX_FLOATS = MAX_TRIS * 3 * FLOATS;

    // Pooled particle SoA (zero GC per frame)
    private final float[] px = new float[MAX_PARTICLES];
    private final float[] py = new float[MAX_PARTICLES];
    private final float[] pz = new float[MAX_PARTICLES];
    private final float[] vx = new float[MAX_PARTICLES];
    private final float[] vy = new float[MAX_PARTICLES];
    private final float[] vz = new float[MAX_PARTICLES];
    private final float[] age = new float[MAX_PARTICLES];
    private final float[] life = new float[MAX_PARTICLES];
    private final float[] size = new float[MAX_PARTICLES];
    private final float[] pr = new float[MAX_PARTICLES];
    private final float[] pg = new float[MAX_PARTICLES];
    private final float[] pb = new float[MAX_PARTICLES];
    private final float[] grav = new float[MAX_PARTICLES];
    private final boolean[] attract = new boolean[MAX_PARTICLES];
    private int nextSlot;

    // Dual wingtip boost trail ring buffers (left=0, right=1)
    private final float[][] tx = new float[2][MAX_TRAIL];
    private final float[][] ty = new float[2][MAX_TRAIL];
    private final float[][] tz = new float[2][MAX_TRAIL];
    private final float[][] tAge = new float[2][MAX_TRAIL];
    private int trailCount;
    private float lastTrailZ = -1e9f;

    // Crosswind streak pool
    private final float[] wx = new float[MAX_WIND];
    private final float[] wy = new float[MAX_WIND];
    private final float[] wz = new float[MAX_WIND];
    private final float[] wLife = new float[MAX_WIND];

    // Authoritative event edge tracking
    private int lastHoney = -1, lastCrashes = -1, lastCheckpoints = -1, lastLevel = -1;
    private float lastEnergy;
    private float dustTimer, windTimer, chargePulse, checkpointPulse, checkpointZ;
    private int rngState = 0x51a7c3d1;

    private final float[] cpuVerts = new float[MAX_FLOATS];
    private final FloatBuffer glBuf;
    private int vbo;
    private int vertCount;

    BearRacerVfx() {
        glBuf = ByteBuffer.allocateDirect(MAX_FLOATS * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    void initGl() {
        int[] ids = new int[1];
        GLES20.glGenBuffers(1, ids, 0);
        vbo = ids[0];
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, MAX_FLOATS * 4, null, GLES20.GL_DYNAMIC_DRAW);
    }

    void release() {
        if (vbo != 0) {
            GLES20.glDeleteBuffers(1, new int[]{vbo}, 0);
            vbo = 0;
        }
        reset();
    }

    void reset() {
        for (int i = 0; i < MAX_PARTICLES; i++) life[i] = 0f;
        for (int i = 0; i < MAX_WIND; i++) wLife[i] = 0f;
        trailCount = 0;
        lastTrailZ = -1e9f;
        lastHoney = -1;
        lastCrashes = -1;
        lastCheckpoints = -1;
        lastLevel = -1;
        lastEnergy = 0f;
        dustTimer = 0f;
        windTimer = 0f;
        chargePulse = 0f;
        checkpointPulse = 0f;
        vertCount = 0;
    }

    void update(float dt, int level, int phase, float carX, float carY, float carZ,
            float speed, float steer, boolean boost, boolean offroad, float energy,
            float wind, int honey, int crashes, int checkpoints, boolean fullDensity) {
        if (level != lastLevel || phase == 0) {
            reset();
            lastLevel = level;
            lastHoney = honey;
            lastCrashes = crashes;
            lastCheckpoints = checkpoints;
            lastEnergy = energy;
            if (phase == 0) return;
        }
        if (dt <= 0f || dt > 0.25f) return;

        // 1. Authoritative event edges (never guess rules in VFX layer)
        if (lastHoney >= 0 && honey > lastHoney) {
            spawnHoneyBurst(carX, carY + 1.0f, carZ + 0.5f, fullDensity ? 10 : 5, honey);
        }
        if (lastCrashes >= 0 && crashes > lastCrashes) {
            spawnCrashBurst(carX, carY + 0.9f, carZ + 0.8f, fullDensity ? 18 : 9, crashes);
        }
        if (lastCheckpoints >= 0 && checkpoints > lastCheckpoints) {
            checkpointPulse = 0.85f;
            checkpointZ = carZ + 2.0f;
        }
        if (lastEnergy < 0.99f && energy >= 0.99f) {
            chargePulse = 0.70f;
        }
        lastHoney = honey;
        lastCrashes = crashes;
        lastCheckpoints = checkpoints;
        lastEnergy = energy;

        // 2. FX-007 Surface-driven rear tire dust (offroad, hard steer, or high speed)
        float dustIntensity = offroad ? 1.0f : (Math.abs(steer) > 0.65f ? 0.55f : (speed > 45f ? 0.25f : 0f));
        if (dustIntensity > 0f && speed > 8f) {
            dustTimer -= dt * dustIntensity * (fullDensity ? 1f : 0.5f);
            if (dustTimer <= 0f) {
                dustTimer = offroad ? 0.032f : 0.075f;
                spawnTireDust(level, carX, carY, carZ, speed, offroad);
            }
        }

        // 3. FX-003 Boost dual wingtip continuous ribbons (distance-gated)
        for (int i = 0; i < trailCount; i++) {
            tAge[0][i] += dt;
            tAge[1][i] += dt;
        }
        while (trailCount > 0 && tAge[0][trailCount - 1] > 0.34f) {
            trailCount--;
        }
        if (boost && Math.abs(carZ - lastTrailZ) > 0.45f) {
            int limit = Math.min(trailCount, MAX_TRAIL - 1);
            for (int i = limit; i > 0; i--) {
                for (int s = 0; s < 2; s++) {
                    tx[s][i] = tx[s][i - 1];
                    ty[s][i] = ty[s][i - 1];
                    tz[s][i] = tz[s][i - 1];
                    tAge[s][i] = tAge[s][i - 1];
                }
            }
            for (int s = 0; s < 2; s++) {
                float side = s == 0 ? -0.82f : 0.82f;
                tx[s][0] = carX + side;
                ty[s][0] = carY + 1.32f;
                tz[s][0] = carZ - 1.28f;
                tAge[s][0] = 0f;
            }
            if (trailCount < MAX_TRAIL) trailCount++;
            lastTrailZ = carZ;
        }

        // 4. FX-006 Crosswind directional streaks
        if (Math.abs(wind) > 0.25f) {
            windTimer -= dt * (fullDensity ? 1f : 0.5f);
            if (windTimer <= 0f) {
                windTimer = 0.08f;
                for (int i = 0; i < MAX_WIND; i++) {
                    if (wLife[i] <= 0f) {
                        wx[i] = carX + (randF() - 0.5f) * 18f - Math.signum(wind) * 5f;
                        wy[i] = carY + 0.8f + randF() * 4.5f;
                        wz[i] = carZ + 6f + randF() * 34f;
                        wLife[i] = 0.55f + randF() * 0.35f;
                        break;
                    }
                }
            }
        }
        for (int i = 0; i < MAX_WIND; i++) {
            if (wLife[i] > 0f) {
                wLife[i] -= dt;
                wx[i] += wind * 14f * dt;
                wz[i] -= speed * 0.15f * dt;
            }
        }

        // 5. Timers & particle integration
        if (chargePulse > 0f) chargePulse = Math.max(0f, chargePulse - dt);
        if (checkpointPulse > 0f) checkpointPulse = Math.max(0f, checkpointPulse - dt);

        for (int i = 0; i < MAX_PARTICLES; i++) {
            if (life[i] <= 0f) continue;
            age[i] += dt;
            if (age[i] >= life[i]) {
                life[i] = 0f;
                continue;
            }
            if (attract[i]) {
                // Converge softly toward car cockpit (FX-011)
                float dx = carX - px[i], dy = (carY + 1.25f) - py[i], dz = carZ - pz[i];
                vx[i] += dx * 9.0f * dt;
                vy[i] += dy * 9.0f * dt;
                vz[i] += dz * 9.0f * dt;
            }
            vy[i] -= grav[i] * dt;
            px[i] += vx[i] * dt;
            py[i] += vy[i] * dt;
            pz[i] += vz[i] * dt;
        }

        rebuildMesh(carX, carY, carZ, wind, energy, boost);
    }

    void draw(int pos, int norm, int col, int surf, int uv) {
        if (vbo == 0 || vertCount == 0) return;
        int stride = FLOATS * 4;
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo);
        GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, stride, 0);
        if (norm >= 0) GLES20.glVertexAttribPointer(norm, 3, GLES20.GL_FLOAT, false, stride, 12);
        GLES20.glVertexAttribPointer(col, 4, GLES20.GL_FLOAT, false, stride, 24);
        GLES20.glVertexAttribPointer(surf, 4, GLES20.GL_FLOAT, false, stride, 40);
        if (uv >= 0) {
            GLES20.glEnableVertexAttribArray(uv);
            GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, stride, 56);
        }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertCount);
    }

    private void spawnTireDust(int level, float carX, float carY, float carZ, float speed, boolean offroad) {
        float r, g, b;
        if (level == 0) { r = 0.92f; g = 0.72f; b = 0.42f; }      // Desert warm sand
        else if (level == 1) { r = 0.94f; g = 0.90f; b = 0.76f; } // Coast white sand
        else if (level == 2) { r = 0.74f; g = 0.78f; b = 0.80f; } // Canyon mist dust
        else { r = 0.65f; g = 0.76f; b = 0.92f; }                 // Bund night mist
        for (int side = -1; side <= 1; side += 2) {
            spawnParticle(
                    carX + side * 0.76f + (randF() - 0.5f) * 0.14f,
                    carY + 0.12f,
                    carZ - 1.05f,
                    side * (0.8f + randF() * 1.4f),
                    0.9f + randF() * (offroad ? 2.0f : 1.0f),
                    -Math.min(12f, speed * 0.2f),
                    offroad ? 0.55f : 0.38f,
                    offroad ? 0.48f : 0.30f,
                    r, g, b, 1.5f, false);
        }
    }

    private void spawnHoneyBurst(float x, float y, float z, int count, int seed) {
        rngState = 0x9e3779b9 ^ (seed * 265443576);
        for (int i = 0; i < count; i++) {
            float ang = i * (float) (Math.PI * 2.0 / count) + randF() * 0.3f;
            float spd = 2.4f + randF() * 2.2f;
            spawnParticle(
                    x + (float) Math.cos(ang) * 0.45f,
                    y + (randF() - 0.2f) * 0.5f,
                    z + (float) Math.sin(ang) * 0.45f,
                    (float) Math.cos(ang) * spd,
                    1.6f + randF() * 2.0f,
                    (float) Math.sin(ang) * spd,
                    0.46f + randF() * 0.18f,
                    0.22f + randF() * 0.10f,
                    1.0f, 0.84f, 0.22f, 0.5f, true);
        }
    }

    private void spawnCrashBurst(float x, float y, float z, int count, int seed) {
        rngState = 0x7f4a7c15 ^ (seed * 1664525);
        // Short bright core flash particle
        spawnParticle(x, y + 0.2f, z, 0f, 0.4f, 0f, 0.18f, 1.45f, 1.0f, 0.88f, 0.52f, 0f, false);
        for (int i = 0; i < count; i++) {
            float ang = randF() * (float) (Math.PI * 2.0);
            float spd = 3.2f + randF() * 6.5f;
            boolean spark = (i & 1) == 0;
            spawnParticle(
                    x, y + 0.1f, z,
                    (float) Math.cos(ang) * spd,
                    2.4f + randF() * 4.2f,
                    (float) Math.sin(ang) * spd,
                    spark ? (0.34f + randF() * 0.22f) : (0.55f + randF() * 0.28f),
                    spark ? 0.18f : 0.55f,
                    spark ? 1.0f : 0.72f,
                    spark ? 0.46f : 0.68f,
                    spark ? 0.14f : 0.64f,
                    spark ? 9.5f : 1.2f, false);
        }
    }

    private void spawnParticle(float x, float y, float z, float vx0, float vy0, float vz0,
            float lifeSec, float sz, float r, float g, float b, float gr, boolean attr) {
        int i = nextSlot;
        nextSlot = (nextSlot + 1) % MAX_PARTICLES;
        px[i] = x; py[i] = y; pz[i] = z;
        vx[i] = vx0; vy[i] = vy0; vz[i] = vz0;
        age[i] = 0f; life[i] = lifeSec; size[i] = sz;
        pr[i] = r; pg[i] = g; pb[i] = b;
        grav[i] = gr; attract[i] = attr;
    }

    private void rebuildMesh(float carX, float carY, float carZ, float wind, float energy, boolean boost) {
        int out = 0;
        // 1. Pooled 3D camera-facing billboard particles (soft radial fade via alpha)
        for (int i = 0; i < MAX_PARTICLES; i++) {
            if (life[i] <= 0f) continue;
            float t = age[i] / life[i];
            float fade = (1f - t) * (1f - t);
            float rad = size[i] * (0.65f + 0.85f * t);
            out = emitDiamondQuad(out, px[i], py[i], pz[i], rad, rad, pr[i], pg[i], pb[i], fade * 0.88f);
        }

        // 2. FX-003 Boost dual wingtip continuous ribbons
        if (trailCount >= 2) {
            for (int s = 0; s < 2; s++) {
                for (int i = 0; i < trailCount - 1; i++) {
                    float a0 = Math.max(0f, 1f - tAge[s][i] / 0.34f);
                    float a1 = Math.max(0f, 1f - tAge[s][i + 1] / 0.34f);
                    float w0 = 0.08f * a0 + 0.015f;
                    float w1 = 0.08f * a1 + 0.015f;
                    out = emitRibbonSeg(out,
                            tx[s][i], ty[s][i], tz[s][i], w0, a0 * 0.85f,
                            tx[s][i + 1], ty[s][i + 1], tz[s][i + 1], w1, a1 * 0.85f,
                            0.36f, 0.84f, 1.0f);
                }
            }
        }

        // 3. FX-006 Crosswind directional streaks
        float windSign = wind >= 0f ? 1f : -1f;
        for (int i = 0; i < MAX_WIND; i++) {
            if (wLife[i] <= 0f) continue;
            float a = Math.min(1f, wLife[i] * 2f) * 0.42f;
            out = emitRibbonSeg(out,
                    wx[i], wy[i], wz[i], 0.045f, 0f,
                    wx[i] + windSign * 3.4f, wy[i], wz[i] - 0.5f, 0.045f, a,
                    0.88f, 0.94f, 1.0f);
        }

        // 4. FX-010 Boost charge-up tail glow & full-charge ready pulse
        if (energy > 0.15f && !boost) {
            float glow = (energy >= 0.99f ? 0.55f : energy * 0.25f) + chargePulse * 0.65f;
            float rad = 0.18f + energy * 0.14f + chargePulse * 0.35f;
            out = emitDiamondQuad(out, carX, carY + 0.54f, carZ - 1.56f, rad, rad * 0.65f,
                    0.38f, 0.88f, 1.0f, Math.min(1f, glow));
        }

        // 5. FX-006 Checkpoint ground sweep bar
        if (checkpointPulse > 0f) {
            float a = checkpointPulse * 0.85f;
            float hw = 5.8f;
            float zc = checkpointZ;
            out = emitRibbonSeg(out,
                    carX - hw, carY + 0.08f, zc, 0.28f, a,
                    carX + hw, carY + 0.08f, zc, 0.28f, a,
                    0.34f, 1.0f, 0.72f);
        }

        vertCount = out / FLOATS;
        if (vbo != 0 && vertCount > 0) {
            glBuf.clear();
            glBuf.put(cpuVerts, 0, out);
            glBuf.flip();
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo);
            GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, out * 4, glBuf);
        }
    }

    private int emitDiamondQuad(int out, float x, float y, float z, float rx, float ry,
            float r, float g, float b, float a) {
        if (out + 6 * FLOATS > MAX_FLOATS) return out;
        // Two triangles forming vertical camera-facing quad; alpha=a at center-weighted vertices
        out = putV(out, x - rx, y, z, r, g, b, 0f);
        out = putV(out, x, y + ry, z, r, g, b, a);
        out = putV(out, x + rx, y, z, r, g, b, 0f);
        out = putV(out, x - rx, y, z, r, g, b, 0f);
        out = putV(out, x + rx, y, z, r, g, b, 0f);
        out = putV(out, x, y - ry, z, r, g, b, a * 0.4f);
        return out;
    }

    private int emitRibbonSeg(int out, float x0, float y0, float z0, float w0, float a0,
            float x1, float y1, float z1, float w1, float a1, float r, float g, float b) {
        if (out + 6 * FLOATS > MAX_FLOATS) return out;
        out = putV(out, x0, y0 - w0, z0, r, g, b, a0);
        out = putV(out, x0, y0 + w0, z0, r, g, b, a0);
        out = putV(out, x1, y1 + w1, z1, r, g, b, a1);
        out = putV(out, x0, y0 - w0, z0, r, g, b, a0);
        out = putV(out, x1, y1 + w1, z1, r, g, b, a1);
        out = putV(out, x1, y1 - w1, z1, r, g, b, a1);
        return out;
    }

    private int putV(int out, float x, float y, float z, float r, float g, float b, float a) {
        cpuVerts[out++] = x; cpuVerts[out++] = y; cpuVerts[out++] = z;
        cpuVerts[out++] = 0f; cpuVerts[out++] = 0f; cpuVerts[out++] = -1f;
        cpuVerts[out++] = r; cpuVerts[out++] = g; cpuVerts[out++] = b; cpuVerts[out++] = a;
        cpuVerts[out++] = BearRacerMesh.LIGHTPOOL; cpuVerts[out++] = 1f;
        cpuVerts[out++] = 0f; cpuVerts[out++] = 1f;
        cpuVerts[out++] = -1f; cpuVerts[out++] = -1f;
        return out;
    }

    private float randF() {
        rngState ^= (rngState << 13);
        rngState ^= (rngState >>> 17);
        rngState ^= (rngState << 5);
        return (rngState & 0x7fffffff) / (float) 0x7fffffff;
    }
}
