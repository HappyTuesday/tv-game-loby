package tv.gamelobby.android;

/** Deterministic world chunks. Uploaded once per course, never rebuilt per frame. */
final class BearRacerCourse {
    static final int CHUNK = 40;
    // Palettes tuned for ACES Filmic tone mapping and distinct per-level moods.
    static final int[] SKY = {0xff527099, 0xff3b8fc7, 0xff5a8fb4, 0xff0b1428};
    static final int[] FOG = {0xffe9a66f, 0xffa7d8dc, 0xffaac2bf, 0xff1e2d48};
    private static final int[] GROUND = {0xffc78e54, 0xffcbb882, 0xff3f5e48, 0xff191f28};
    private static final int[] ASPHALT = {0xff34373c, 0xff373e45, 0xff495058, 0xff1b212a};

    static float height(float z) {
        return .6f * (float) Math.sin(z * .008f);
    }

    static float center(int level, float z) {
        return BearRacerBoard.roadOffset(level, z);
    }

    private static float bridgeCable(float z) {
        if (z <= 620f) {
            float t = Math.max(0f, (z - 300f) / 320f);
            return 2.5f + 22.5f * t * t;
        }
        if (z <= 1130f) {
            float u = (z - 875f) / 255f;
            return 4.0f + 21.0f * u * u;
        }
        float t = Math.max(0f, (1450f - z) / 320f);
        return 2.5f + 22.5f * t * t;
    }

    static final class ChunkData {
        final float[] terrain;
        final float[] lights;
        final float[] props;
        final float[] foliage;

        ChunkData(float[] terrain, float[] lights, float[] props, float[] foliage) {
            this.terrain = terrain;
            this.lights = lights;
            this.props = props;
            this.foliage = foliage;
        }
    }

    static BearRacerMesh build(int level, int index) {
        ChunkData data = buildChunkData(level, index, null);
        return new BearRacerMesh(data.terrain, BearRacerMesh.FLOATS);
    }

    static BearRacerMesh buildLights(int level, int index) {
        ChunkData data = buildChunkData(level, index, null);
        return data.lights != null ? new BearRacerMesh(data.lights, BearRacerMesh.FLOATS) : null;
    }

    /** Pure-CPU deterministic chunk builder safe for background HandlerThread streaming. */
    static ChunkData buildChunkData(int level, int index, BearRacerScenery sc) {
        BearRacerMesh.Builder mesh = new BearRacerMesh.Builder(false);
        BearRacerMesh.Builder lightMesh = new BearRacerMesh.Builder(false);
        BearRacerMesh.Builder propsMesh = new BearRacerMesh.Builder(true);
        BearRacerMesh.Builder foliageMesh = new BearRacerMesh.Builder(true);
        float start = index * CHUNK;
        for (float z = start; z < start + CHUNK; z += 4f) {
            float next = z + 4f;
            float a = center(level, z), b = center(level, next);
            float y = height(z), y2 = height(next);
            BearRacerBoard.Zone zone = BearRacerBoard.zoneAt(level, z);
            boolean bridge = zone == BearRacerBoard.Zone.BRIDGE;
            float ground = bridge ? -23f : -.12f;
            mesh.surface(BearRacerMesh.GROUND, .96f, 0, .25f);
            strip(mesh, a, y + ground, z, b, y2 + ground, next, -340, 340, GROUND[level]);
            if (level == 1 || bridge) {
                mesh.surface(BearRacerMesh.WATER, .14f, 0f, .125f);
                strip(mesh, a, y + (bridge ? -22.8f : -.08f), z,
                        b, y2 + (bridge ? -22.8f : -.08f), next,
                        bridge ? -340 : 13, 340, level == 1 ? 0xff1e8296 : 0xff296b68);
            }
            if (level == 3) {
                mesh.surface(BearRacerMesh.WATER, .16f, 0f, .125f);
                // Keep river above the ground strip, continuous across chunks.
                strip(mesh, a, y - .08f, z, b, y2 - .08f, next, -100, -12, 0xff0f2033);
            }
            int shoulder = bridge ? 0xff7b8682 : level == 0 ? 0xffb99a6c : 0xff8d928a;
            int shoulderOuter = BearRacerMesh.Builder.shade(shoulder, .76f);
            mesh.surface(BearRacerMesh.STONE, .90f, 0, .5f);
            stripShaded(mesh, a, y - .045f, z, b, y2 - .045f, next, -8, -6, shoulderOuter, shoulder);
            stripShaded(mesh, a, y - .045f, z, b, y2 - .045f, next, 6, 8, shoulder, shoulderOuter);

            int roadColor = ASPHALT[level];
            int roadDust = BearRacerMesh.Builder.shade(roadColor, .80f);
            int roadTrack = BearRacerMesh.Builder.shade(roadColor, .90f);
            mesh.surface(BearRacerMesh.ROAD, .88f, 0, 2);
            // Road-edge dust AO and subtle lane wear strips along the curved deck.
            stripShaded(mesh, a, y, z, b, y2, next, -6f, -4.9f, roadDust, roadColor);
            stripShaded(mesh, a, y, z, b, y2, next, -4.9f, -1.6f, roadColor, roadTrack);
            stripShaded(mesh, a, y, z, b, y2, next, -1.6f, 1.6f, roadTrack, roadTrack);
            stripShaded(mesh, a, y, z, b, y2, next, 1.6f, 4.9f, roadTrack, roadColor);
            stripShaded(mesh, a, y, z, b, y2, next, 4.9f, 6f, roadColor, roadDust);

            mesh.surface(BearRacerMesh.PAINT, .64f, 0, 2);
            strip(mesh, a, y + .012f, z, b, y2 + .012f, next, -5.9f, -5.76f, 0xffe9e6cb);
            strip(mesh, a, y + .012f, z, b, y2 + .012f, next, 5.76f, 5.9f, 0xffe9e6cb);
            if (((int) z / 4) % 3 != 2) {
                for (int side : new int[]{-1, 1}) {
                    strip(mesh, a, y + .014f, z, b, y2 + .014f, next,
                            side * 2f - .055f, side * 2f + .055f, 0xffecebd7);
                }
            }
            // Reflective cat's-eye road studs in night & tunnel segments (flat flush micro-narrative).
            if (sc != null && sc.catseyeStud != null && ((int) z) % 24 == 0
                    && (level == 3 || zone == BearRacerBoard.Zone.TUNNEL)) {
                for (int side : new int[]{-1, 1}) {
                    propsMesh.appendRaw(sc.catseyeStud, a + side * 2f, y + .006f, z, 0f,
                            1f, 1f, 1f, 1f, 1f, 1f);
                }
            }
            if (bridge || level == 1 || level == 3) {
                mesh.surface(BearRacerMesh.METAL, .34f, .70f, 2);
                int postColor = 0xffb2c1be;
                int postBase = BearRacerMesh.Builder.shade(postColor, .54f);
                for (int side : new int[]{-1, 1}) {
                    float x = side * 6.7f;
                    mesh.tube(a + x, y + .78f, z, b + x, y2 + .78f, next, .065f, 0xff9baeb1, 6);
                    mesh.tube(a + x, y + .40f, z, b + x, y2 + .40f, next, .042f, 0xff798c91, 6);
                    mesh.boxAO(a + x, y, z, .13f, 1.0f, .13f, postBase, postColor);
                    if (bridge) {
                        float cable = bridgeCable(z);
                        float cable2 = bridgeCable(next);
                        mesh.tube(a + x, y + cable, z, b + x, y2 + cable2, next, .095f, 0xffd9ded7, 6);
                        mesh.tube(a + x, y + 1, z, a + x, y + cable, z, .026f, 0xffc4d2d1, 5);
                    }
                }
            }
            if (zone == BearRacerBoard.Zone.TUNNEL) tunnel(mesh, a, y, z, b, y2, next);

            // Roadside organic shrub / grass / scrub tufts strictly outside ROAD_HALF_WIDTH + 0.4f.
            if (sc != null && !bridge && zone != BearRacerBoard.Zone.TUNNEL && ((int) z) % 8 == 0) {
                float j1 = noise((int) z, level * 13 + 3);
                float j2 = noise((int) z, level * 17 + 7);
                if (level == 0 && sc.desertScrubFoliage != null) {
                    for (int side : new int[]{-1, 1}) {
                        float sx = a + side * (8.4f + (side < 0 ? j1 : j2) * 5.2f);
                        float scl = 0.72f + j1 * 0.55f;
                        foliageMesh.appendRaw(sc.desertScrubFoliage, sx, y - .12f, z + j2 * 3f,
                                j1 * 6.28f, scl, scl, scl, 0.80f, 0.74f, 0.58f);
                    }
                } else if ((level == 1 || level == 2) && sc.shrubFoliage != null) {
                    int[] sides = level == 1 ? new int[]{-1} : new int[]{-1, 1};
                    for (int side : sides) {
                        float sx = a + side * (8.3f + (side < 0 ? j1 : j2) * 3.8f);
                        float scl = 0.78f + j2 * 0.65f;
                        foliageMesh.appendRaw(sc.shrubFoliage, sx, y - .12f, z + j1 * 2.5f,
                                j2 * 6.28f, scl, scl, scl, 0.64f + 0.08f * j1, 0.74f, 0.58f);
                    }
                }
            }

            if (((int) z) % 12 == 0 && zone != BearRacerBoard.Zone.TUNNEL) {
                float side = (((int) z / 12) & 1) == 0 ? -1 : 1;
                float n = noise((int) z, 9);
                float x = a + side * (9 + n * 4);
                float yaw = noise((int) z, 5) * 6.283f;
                if (level == 0) {
                    float scl = 0.92f + noise((int) z, 2) * 0.55f;
                    if (sc != null && sc.cactusHero != null) {
                        float cactusYaw = (noise((int) z, 5) - 0.5f) * 1.1f;
                        propsMesh.appendRaw(sc.cactusHero, x, y - .12f, z, cactusYaw, scl, scl, scl, 0.88f, 0.92f, 0.84f);
                    } else {
                        cactus(mesh, x, y - .12f, z, 1.1f + noise((int) z, 2));
                    }
                }
                if (level == 1 && side < 0) {
                    if (sc != null && sc.palmTrunk != null && sc.palmFoliage != null) {
                        float scl = 0.92f + n * 0.30f;
                        // Lean gently out toward the ocean (+X)
                        float palmYaw = -0.35f + (n - 0.5f) * 0.6f;
                        propsMesh.appendRaw(sc.palmTrunk, x, y - .12f, z, palmYaw, scl, scl, scl, 0.92f, 0.90f, 0.86f);
                        foliageMesh.appendRaw(sc.palmFoliage, x, y - .12f, z, palmYaw, scl, scl, scl, 0.70f, 0.78f, 0.64f);
                    } else {
                        palm(mesh, x, y - .12f, z);
                    }
                }
                if (level == 2 && !bridge) {
                    if (sc != null && sc.canopyTrunk != null && sc.canopyFoliage != null) {
                        float scl = 0.90f + n * 0.42f;
                        propsMesh.appendRaw(sc.canopyTrunk, x, y - .12f, z, yaw, scl, scl, scl, 0.90f, 0.88f, 0.84f);
                        foliageMesh.appendRaw(sc.canopyFoliage, x, y - .12f, z, yaw, scl, scl, scl, 0.68f, 0.78f, 0.66f);
                    } else {
                        tree(mesh, x, y - .12f, z);
                    }
                }
                if (level == 3) {
                    lamp(mesh, a + side * 8, y - .045f, z);
                    lightMesh.lightPool(a + side * 5.6f, y + .022f, z, 4.4f, 5.2f, 0xffffc86b, 16);
                    // Roadside street trees along the right Bund promenade illuminated by streetlamps
                    if (side > 0 && ((int) z) % 24 == 0 && sc != null
                            && sc.canopyTrunk != null && sc.canopyFoliage != null) {
                        float scl = 0.78f + n * 0.16f;
                        propsMesh.appendRaw(sc.canopyTrunk, a + 11.4f, y - .12f, z + 6f, yaw,
                                scl, scl, scl, 0.72f, 0.78f, 0.85f);
                        foliageMesh.appendRaw(sc.canopyFoliage, a + 11.4f, y - .12f, z + 6f, yaw,
                                scl, scl, scl, 0.65f, 0.74f, 0.78f);
                    }
                }
            }
        }
        scenery(mesh, propsMesh, foliageMesh, level, start, index, sc);
        return new ChunkData(
                mesh.array(),
                lightMesh.isEmpty() ? null : lightMesh.array(),
                propsMesh.isEmpty() ? null : propsMesh.array(),
                foliageMesh.isEmpty() ? null : foliageMesh.array());
    }

    private static void strip(BearRacerMesh.Builder m, float a, float y, float z,
            float b, float y2, float next, float left, float right, int color) {
        m.quad(a + left, y, z, a + left + (b - a), y2, next,
                b + right, y2, next, a + right, y, z, color, 0);
    }

    private static void stripShaded(BearRacerMesh.Builder m, float a, float y, float z,
            float b, float y2, float next, float left, float right, int cLeft, int cRight) {
        m.quadShaded(a + left, y, z, cLeft, a + left + (b - a), y2, next, cLeft,
                b + right, y2, next, cRight, a + right, y, z, cRight, 0);
    }

    private static void tunnel(BearRacerMesh.Builder m, float a, float y, float z,
            float b, float y2, float next) {
        m.surface(BearRacerMesh.STONE, .87f, 0, .25f);
        for (int i = 0; i < 24; i++) {
            double t = i * Math.PI / 24, t2 = (i + 1) * Math.PI / 24;
            float x = (float) Math.cos(t) * 7.3f, top = (float) Math.sin(t) * 7.7f + .1f;
            float x2 = (float) Math.cos(t2) * 7.3f, top2 = (float) Math.sin(t2) * 7.7f + .1f;
            m.quad(a + x, y + top, z, b + x, y2 + top, next, b + x2, y2 + top2, next,
                    a + x2, y + top2, z, i % 6 == 0 ? 0xff5e656a : 0xff495158, 0);
        }
        m.surface(BearRacerMesh.METAL, .40f, .40f, 1);
        if (((int) z) % 12 == 0) {
            for (int i = 0; i < 16; i++) {
                double t = i * Math.PI / 16, t2 = (i + 1) * Math.PI / 16;
                m.tube(a + (float) Math.cos(t) * 7.22f, y + (float) Math.sin(t) * 7.62f + .1f, z,
                        a + (float) Math.cos(t2) * 7.22f, y + (float) Math.sin(t2) * 7.62f + .1f, z,
                        .05f, 0xff9aa09c, 5);
            }
            for (int side : new int[]{-1, 1}) {
                float x = a + side * 5.5f;
                m.quad(x - .16f, y + 5.1f, z - .8f, x + .16f, y + 5.1f, z - .8f,
                        x + .16f, y + 5.1f, z + .8f, x - .16f, y + 5.1f, z + .8f, 0xffffe3a2, 1);
                m.box(a + side * 6.95f, y + .2f, z, .14f, .38f, .3f, 0xffedbb53);
            }
        }
    }

    private static void scenery(BearRacerMesh.Builder m, BearRacerMesh.Builder props,
            BearRacerMesh.Builder foliage, int level, float z, int index, BearRacerScenery sc) {
        float x = center(level, z), y = height(z);
        for (int side : new int[]{-1, 1}) {
            float n = noise(index, side + 4);
            float yaw = noise(index, side + 19) * 6.283f;
            if (level == 0) {
                m.surface(BearRacerMesh.GROUND, .98f, 0, .125f);
                m.ellipsoid(x + side * (48 + n * 26), y - 5, z + 20, 36 + n * 24, 9 + n * 13, 30,
                        index % 2 == 0 ? 0xffc69462 : 0xffb48558, 24, 12);
                m.surface(BearRacerMesh.STONE, .95f, 0, .125f);
                int mesaTop = 0xffb39072;
                m.frustumSmooth(x + side * 145, y - 6, z + 16, 62, 26, 22 + n * 20,
                        BearRacerMesh.Builder.shade(mesaTop, .65f), mesaTop, 16);
                if (sc != null && sc.desertRock != null) {
                    float rs = 0.85f + n * 1.15f;
                    props.appendRaw(sc.desertRock, x + side * (16 + n * 16), y - .12f, z + 14 + n * 14,
                            yaw, rs, rs * 0.9f, rs, 1f, 0.96f, 0.92f);
                }
            } else if (level == 1) {
                if (side < 0) {
                    m.surface(BearRacerMesh.GROUND, .96f, 0, .125f);
                    m.ellipsoid(x - 66, y - 8, z + 18, 40, 18 + n * 22, 34, 0xff5a7d65, 24, 12);
                    if (sc != null && sc.canopyTrunk != null && sc.canopyFoliage != null) {
                        float ts = 1.05f + n * 0.45f;
                        props.appendRaw(sc.canopyTrunk, x - 18, y - .12f, z + 10, yaw, ts, ts, ts, 0.90f, 0.88f, 0.84f);
                        foliage.appendRaw(sc.canopyFoliage, x - 18, y - .12f, z + 10, yaw, ts, ts, ts, 0.68f, 0.78f, 0.64f);
                    } else {
                        tree(m, x - 18, y - .12f, z + 10);
                    }
                    if (sc != null && sc.cliffRock != null) {
                        float rs = 0.9f + n * 0.95f;
                        props.appendRaw(sc.cliffRock, x - 24 - n * 8, y - .12f, z + 24, yaw, rs, rs * 0.85f, rs, 1f, 1f, 1f);
                    }
                } else if (index % 4 == 1) {
                    m.surface(BearRacerMesh.WOOD, .85f, 0, 1);
                    m.boxAO(x + 65 + n * 18, y + .1f, z + 16, 1.8f, .6f, 4.3f, 0xff9a8a6c, 0xffeee8d1);
                    m.surface(BearRacerMesh.PAINT, .60f, 0, 1);
                    m.triangle(x + 65 + n * 18, y + 1, z + 16, x + 65 + n * 18, y + 7.2f, z + 16,
                            x + 68 + n * 18, y + 1, z + 16, 0xfff8f1dc, 0);
                }
            } else if (level == 2) {
                m.surface(BearRacerMesh.STONE, .95f, 0, .25f);
                m.ellipsoid(x + side * (64 + n * 24), -24, z + 20, 40 + n * 20, 38 + n * 28, 36,
                        index % 2 == 0 ? 0xff4c6958 : 0xff627f6d, 24, 12);
                boolean inBridge = BearRacerBoard.zoneAt(level, z + 16) == BearRacerBoard.Zone.BRIDGE;
                if (sc != null && sc.cliffRock != null) {
                    float rs = 1.6f + n * 2.0f;
                    float ry = inBridge ? -22.8f : y - .12f;
                    float rx = x + side * (inBridge ? (24 + n * 16) : (15 + n * 10));
                    props.appendRaw(sc.cliffRock, rx, ry, z + 16 + n * 12, yaw, rs, rs * 1.15f, rs, 0.94f, 0.98f, 0.95f);
                }
                // Hillside gnarled trees perched along upper gorge rims for layered depth
                if (sc != null && sc.canopyTrunk != null && sc.canopyFoliage != null && !inBridge) {
                    float ts = 1.15f + n * 0.55f;
                    float tx = x + side * (22 + n * 12);
                    props.appendRaw(sc.canopyTrunk, tx, y + 1.8f, z + 26, yaw, ts, ts, ts, 0.88f, 0.90f, 0.88f);
                    foliage.appendRaw(sc.canopyFoliage, tx, y + 1.8f, z + 26, yaw, ts, ts, ts, 0.66f, 0.76f, 0.66f);
                }
                for (float towerZ : new float[]{620f, 1130f}) {
                    if (towerZ >= z && towerZ < z + CHUNK) {
                        m.surface(BearRacerMesh.STONE, .74f, 0, .5f);
                        float cx = center(level, towerZ), h = height(towerZ);
                        int towerCol = 0xffbdc9c4;
                        int towerBase = BearRacerMesh.Builder.shade(towerCol, .56f);
                        m.boxAO(cx + side * 7f, h - 23f, towerZ, 1.7f, 48f, 2.4f, towerBase, towerCol);
                        m.boxAO(cx + side * 7f, h + 24f, towerZ, 2.1f, 2.2f, 2.8f, towerBase, 0xffced9d4);
                        if (side == 1) {
                            m.boxAO(cx, h + 21f, towerZ, 15.2f, 1.6f, 2.1f, towerBase, 0xffccd6d1);
                            m.boxAO(cx, h + 9f, towerZ, 13.6f, 1.1f, 1.6f, towerBase, 0xffc0cbc6);
                        }
                    }
                }
            } else if (side < 0) {
                // Pudong skyline across the river; Oriental Pearl Tower appears strictly once.
                if (sc != null && sc.pudongTower != null) {
                    float sw = 0.72f + n * 0.65f;
                    float sh = 0.45f + n * 0.75f;
                    props.appendRaw(sc.pudongTower, x - 115, y - .12f, z + 10, 0f, sw, sh, sw, 1f, 1f, 1f);
                } else {
                    int skyColor = index % 2 == 0 ? 0xff3b4d66 : 0xff465a75;
                    building(m, x - 115, y - .12f, z + 10, 8 + n * 8, 18 + n * 44, 14, skyColor,
                            index, 1, -1);
                }
                if (index == 28) {
                    if (sc != null && sc.orientalPearl != null) {
                        props.appendRaw(sc.orientalPearl, x - 89, y - .12f, z + 12, 0f, 0.85f, 0.85f, 0.85f, 1f, 1f, 1f);
                    } else {
                        m.surface(BearRacerMesh.METAL, .36f, .55f, .5f);
                        m.frustumSmooth(x - 89, y - .12f, z + 12, 1.5f, 1.0f, 44f, 0xff5d647a, 0xffa6aec4, 16);
                        m.ellipsoid(x - 89, y + 16.88f, z + 12, 6, 5.7f, 6, 0xffc85d7e, 24, 12);
                        m.ellipsoid(x - 89, y + 34.88f, z + 12, 3.6f, 3.5f, 3.6f, 0xffde7b9b, 20, 10);
                        m.coneSmooth(x - 89, y + 41.88f, z + 12, .85f, 10f, 0xffc6c9d4, 0xffffffff, 12);
                        for (int leg = -1; leg <= 1; leg++) {
                            double angle = leg * Math.PI * 2 / 3;
                            m.tube(x - 89 + (float) Math.cos(angle) * 6.5f, y - .12f, z + 12 + (float) Math.sin(angle) * 6.5f,
                                    x - 89, y + 15.88f, z + 12, .42f, 0xffb0b4c1, 6);
                        }
                    }
                }
            } else {
                // Varied historic Bund silhouettes along the right embankment.
                int style = index % 3;
                BearRacerMesh.RawMesh facade = sc == null ? null
                        : (style == 0 ? sc.bundFacadeA : style == 1 ? sc.bundFacadeB : sc.bundFacadeC);
                if (facade != null) {
                    float sh = 0.88f + n * 0.32f;
                    props.appendRaw(facade, x + 21.5f + n * 3f, y - .12f, z + 18, 0f, 1.0f, sh, 1.65f, 1f, 1f, 1f);
                } else {
                    int wallColor = style == 0 ? 0xff9f8c76 : style == 1 ? 0xff7a808a : 0xff8c7d6d;
                    float bh = style == 0 ? 14f + n * 6f : style == 1 ? 11f + n * 5f : 17f + n * 8f;
                    building(m, x + 19 + n * 4f, y - .12f, z + 18, 10f, bh, 18f, wallColor, index, style, 1);
                }
            }
        }
    }

    private static void building(BearRacerMesh.Builder m, float x, float y, float z,
            float w, float h, float d, int color, int seed, int style, int riverSide) {
        m.surface(BearRacerMesh.STONE, .84f, 0, .25f);
        int baseColor = BearRacerMesh.Builder.shade(color, .46f);
        m.boxAO(x, y, z, w, h, d, baseColor, color);
        m.boxAO(x, y + h, z, w + 1.0f, .36f, d + 1.0f, color, 0xffc8c6b8);
        for (float floor = 4; floor < h; floor += 6) {
            m.box(x, y + floor, z, w + .24f, .16f, d + .24f, 0xffbdb4a4);
        }
        if (riverSide > 0) {
            if (style == 0) {
                // Customs-style clock tower with glowing dial.
                m.boxAO(x - w * .15f, y + h + .3f, z, 3.6f, 6.2f, 3.6f, color, 0xffc2b7a3);
                m.coneSmooth(x - w * .15f, y + h + 6.5f, z, 2.2f, 3.2f, 0xff49786b, 0xff5f9486, 8);
                m.surface(BearRacerMesh.PAINT, .20f, 0, 1);
                m.quad(x - w * .15f - 1.82f, y + h + 2.8f, z - .9f,
                        x - w * .15f - 1.82f, y + h + 4.6f, z - .9f,
                        x - w * .15f - 1.82f, y + h + 4.6f, z + .9f,
                        x - w * .15f - 1.82f, y + h + 2.8f, z + .9f, 0xffffe5a3, 1);
            } else if (style == 1) {
                // Heritage bank dome + attached facade colonnade.
                m.ellipsoid(x, y + h + .2f, z, w * .38f, 4.2f, d * .28f, 0xff4b7369, 16, 8);
                for (int i = -1; i <= 1; i++) {
                    m.frustumSmooth(x - w / 2 - .3f, y, z + i * 4.5f, .42f, .36f, 4.6f,
                            baseColor, 0xffcbbda5, 10);
                }
            } else {
                // Art-Deco green pyramidal roof spire with flat facets.
                m.pyramid(x, y + h + .3f, z, Math.min(w, d) * .45f, 7.5f,
                        0xff386459, 0xff4e8777);
            }
        }
        m.surface(BearRacerMesh.PAINT, .22f, .2f, 1);
        float roadFaceX = x + (riverSide < 0 ? w / 2 + .02f : -(w / 2 + .02f));
        int idx = 0;
        for (float floor = 2.4f; floor < h - 1.2f; floor += 3f) {
            for (float dz = -d / 2 + 1.8f; dz < d / 2 - 1.0f; dz += 3f) {
                if (noise(seed * 19 + idx++, 31) > .34f) {
                    m.quad(roadFaceX, y + floor, z + dz - .42f,
                            roadFaceX, y + floor + 1.05f, z + dz - .42f,
                            roadFaceX, y + floor + 1.05f, z + dz + .42f,
                            roadFaceX, y + floor, z + dz + .42f, 0xffffb852, .9f);
                }
            }
        }
        // Also populate windows on the front facade facing oncoming traffic.
        float nearZ = z - d / 2 - .02f;
        for (float floor = 2.4f; floor < h - 1.2f; floor += 3f) {
            for (float wx = -w / 2 + 1.8f; wx < w / 2 - 1.0f; wx += 3f) {
                if (noise(seed * 23 + idx++, 47) > .42f) {
                    m.quad(x + wx - .42f, y + floor, nearZ,
                            x + wx - .42f, y + floor + 1.05f, nearZ,
                            x + wx + .42f, y + floor + 1.05f, nearZ,
                            x + wx + .42f, y + floor, nearZ, 0xffffb852, .9f);
                }
            }
        }
    }

    private static void cactus(BearRacerMesh.Builder m, float x, float y, float z, float s) {
        m.surface(BearRacerMesh.FOLIAGE, .86f, 0, 2);
        int top = 0xff4a805c;
        int base = BearRacerMesh.Builder.shade(top, .52f);
        // Flat base grounded firmly on the sand with bottom AO darkening.
        m.frustumSmooth(x, y, z, .22f * s, .20f * s, 2.15f * s, base, top, 12);
        m.ellipsoid(x, y + 2.15f * s, z, .20f * s, .25f * s, .20f * s, top, 12, 6);
        for (int side : new int[]{-1, 1}) {
            m.tube(x + side * .12f * s, y + 1.15f * s, z,
                    x + side * .64f * s, y + 1.18f * s, z, .14f * s, 0xff518661, 10);
            m.ellipsoid(x + side * .64f * s, y + 1.18f * s, z,
                    .14f * s, .14f * s, .14f * s, 0xff518661, 10, 6);
            m.frustumSmooth(x + side * .64f * s, y + 1.18f * s, z,
                    .14f * s, .13f * s, .82f * s, 0xff4b7e5b, 0xff558c65, 10);
            m.ellipsoid(x + side * .64f * s, y + 2.00f * s, z,
                    .13f * s, .16f * s, .13f * s, 0xff558c65, 10, 5);
        }
    }

    private static void palm(BearRacerMesh.Builder m, float x, float y, float z) {
        m.surface(BearRacerMesh.WOOD, .92f, 0, 1);
        int trunk = 0xff8d7252;
        int trunkBase = BearRacerMesh.Builder.shade(trunk, .52f);
        for (int j = 0; j < 4; j++) {
            int bc = j == 0 ? trunkBase : trunk;
            m.frustumSmooth(x + j * .15f, y + j * 1.5f, z,
                    .23f - j * .025f, .205f - j * .025f, 1.5f, bc, trunk, 10);
        }
        m.surface(BearRacerMesh.FOLIAGE, .80f, 0, 1);
        for (int i = 0; i < 7; i++) {
            double a = i * Math.PI * 2 / 7;
            float dx = (float) Math.cos(a), dz = (float) Math.sin(a);
            for (int j = 0; j < 3; j++) {
                float t = j / 3f, u = (j + 1) / 3f, w = .44f * (1 - t), w2 = .44f * (1 - u) + .025f;
                float h = y + 6.2f + .9f * t - 2.5f * t * t, h2 = y + 6.2f + .9f * u - 2.5f * u * u;
                m.quad(x + .6f + dx * t * 3.8f - dz * w, h, z + dz * t * 3.8f + dx * w,
                        x + .6f + dx * u * 3.8f - dz * w2, h2, z + dz * u * 3.8f + dx * w2,
                        x + .6f + dx * u * 3.8f + dz * w2, h2, z + dz * u * 3.8f - dx * w2,
                        x + .6f + dx * t * 3.8f + dz * w, h, z + dz * t * 3.8f - dx * w,
                        0xff4b8563, 0);
            }
        }
    }

    private static void tree(BearRacerMesh.Builder m, float x, float y, float z) {
        m.surface(BearRacerMesh.WOOD, .95f, 0, 1);
        int trunk = 0xff7e694f;
        m.frustumSmooth(x, y, z, .24f, .17f, 2.2f, BearRacerMesh.Builder.shade(trunk, .52f), trunk, 10);
        m.surface(BearRacerMesh.FOLIAGE, .90f, 0, 1);
        m.ellipsoid(x, y + 3.7f, z, 1.9f, 2.9f, 1.7f, 0xff3b7059, 14, 9);
        m.ellipsoid(x - .7f, y + 3.1f, z - .4f, 1.3f, 1.7f, 1.3f, 0xff528669, 14, 9);
    }

    private static void lamp(BearRacerMesh.Builder m, float x, float y, float z) {
        m.surface(BearRacerMesh.METAL, .34f, .7f, 2);
        float side = x - center(3, z) > 0 ? -1 : 1;
        int pole = 0xff899b9e;
        m.frustumSmooth(x, y, z, .11f, .07f, 6f, BearRacerMesh.Builder.shade(pole, .48f), pole, 8);
        m.tube(x, y + 6, z, x + side * 1.5f, y + 6.1f, z, .06f, pole, 6);
        m.quad(x + side * 1.5f - .38f, y + 6.02f, z - .20f,
                x + side * 1.5f + .38f, y + 6.02f, z - .20f,
                x + side * 1.5f + .38f, y + 6.02f, z + .20f,
                x + side * 1.5f - .38f, y + 6.02f, z + .20f, 0xffffe090, 1);
    }

    private static float noise(int index, int salt) {
        int n = index * 374761393 + salt * 668265263;
        n = (n ^ (n >>> 13)) * 1274126177;
        return ((n ^ (n >>> 16)) & 65535) / 65535f;
    }
}
