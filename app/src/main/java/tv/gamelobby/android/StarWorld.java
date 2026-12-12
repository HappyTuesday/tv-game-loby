package tv.gamelobby.android;

import java.util.Locale;
import java.util.Random;

/**
 * The complete star-fighter simulation. It deliberately has no Android types so the
 * wave, collision and scoring rules can be exercised independently from rendering.
 */
final class StarWorld {
    static final float WIDTH = 1920f;
    static final float HEIGHT = 1080f;

    enum Mode { TITLE, PLAYING, OVER }

    interface Listener {
        void onPlayerShot();
        void onEnemyShot();
        void onHit();
        void onExplosion(boolean big);
        void onPickup(int kind);
        void onShieldHit();
        void onHurt();
        void onBomb();
        void onWave(int wave);
        void onBoss();
        void onGameOver();
        void onStart();
    }

    static final int SCOUT = 0, DART = 1, GUNNER = 2, HEAVY = 3, BOSS = 4;
    static final int PICK_POWER = 0, PICK_SHIELD = 1, PICK_BOMB = 2;

    private static final int MAX_ENEMIES = 80;
    private static final int MAX_SHOTS = 640;
    private static final int MAX_PICKUPS = 24;
    private static final int MAX_PARTICLES = 620;
    private static final int MAX_RINGS = 34;
    private static final int MAX_FLOATERS = 40;
    private static final float PLAYER_SPEED = 790f;
    private static final float PLAYER_RADIUS = 25f;
    private static final float SHIELD_RADIUS = 44f;

    private final Random random;
    private final Listener listener;
    final Enemy[] enemies = new Enemy[MAX_ENEMIES];
    final Shot[] shots = new Shot[MAX_SHOTS];
    final Pickup[] pickups = new Pickup[MAX_PICKUPS];
    final Particle[] particles = new Particle[MAX_PARTICLES];
    final Ring[] rings = new Ring[MAX_RINGS];
    final Floater[] floaters = new Floater[MAX_FLOATERS];

    Mode mode = Mode.TITLE;
    float playerX = WIDTH / 2f, playerY = HEIGHT - 160f;
    float playerVx, playerVy, tilt;
    float invulnerable, shieldDelay, shieldRegenTimer, fireCooldown;
    float shake, waveBanner, bossBanner;
    float elapsed;
    boolean firing;
    int score, lives = 3, shield = 3, power = 1, bombs = 2;
    int wave, combo, kills, shotsFired, shotsHit;
    float comboTimer;
    private boolean clearing = true;
    private float waveDelay = 1.8f;

    StarWorld(long seed, Listener listener) {
        this.random = new Random(seed);
        this.listener = listener;
        for (int i = 0; i < enemies.length; i++) enemies[i] = new Enemy();
        for (int i = 0; i < shots.length; i++) shots[i] = new Shot();
        for (int i = 0; i < pickups.length; i++) pickups[i] = new Pickup();
        for (int i = 0; i < particles.length; i++) particles[i] = new Particle();
        for (int i = 0; i < rings.length; i++) rings[i] = new Ring();
        for (int i = 0; i < floaters.length; i++) floaters[i] = new Floater();
    }

    void setInput(float keyX, float keyY, float axisX, float axisY) {
        this.keyX = clamp(keyX, -1f, 1f);
        this.keyY = clamp(keyY, -1f, 1f);
        this.axisX = clamp(axisX, -1f, 1f);
        this.axisY = clamp(axisY, -1f, 1f);
    }

    private float keyX, keyY, axisX, axisY;

    void setFiring(boolean firing) {
        this.firing = firing;
    }

    boolean dropBomb() {
        if (mode != Mode.PLAYING || bombs <= 0) return false;
        bombs--;
        invulnerable = Math.max(invulnerable, 1.25f);
        shake = Math.max(shake, 24f);
        listener.onBomb();
        // The bomb clears the screen of bullets and heavily damages everything present.
        for (Shot shot : shots) {
            if (shot.active && !shot.friendly) {
                shot.active = false;
                addScore(10);
                spawnSpark(shot.x, shot.y, 0xff7df7ff, 2);
            }
        }
        for (Enemy enemy : enemies) {
            if (!enemy.active) continue;
            enemy.hitFlash = .12f;
            enemy.hp -= enemy.type == BOSS ? 18 : 8;
            if (enemy.hp <= 0) killEnemy(enemy, true);
        }
        for (int i = 0; i < 3; i++) addRing(playerX, playerY, 80 + i * 26, 0.55f, 380, 0xff8ef7ff, 8);
        for (int i = 0; i < 80; i++) spawnParticle(playerX, playerY,
                (random.nextFloat() - .5f) * 1600, (random.nextFloat() - .5f) * 1200,
                0xff8ef7ff, .35f + random.nextFloat() * .55f, 2f + random.nextFloat() * 5f, 0, -120);
        waveBanner = Math.max(waveBanner, .6f);
        return true;
    }

    void startRun(long seed) {
        random.setSeed(seed);
        clearEntities();
        mode = Mode.PLAYING;
        playerX = WIDTH / 2f;
        playerY = HEIGHT - 160f;
        playerVx = playerVy = tilt = 0;
        score = 0;
        lives = 3;
        shield = 3;
        power = 1;
        bombs = 2;
        wave = 0;
        combo = 0;
        comboTimer = 0;
        kills = 0;
        shotsFired = 0;
        shotsHit = 0;
        elapsed = 0;
        invulnerable = 1.8f;
        shieldDelay = 0;
        shieldRegenTimer = 0;
        fireCooldown = 0;
        shake = 0;
        waveBanner = 0;
        bossBanner = 0;
        clearing = true;
        waveDelay = 1.5f;
        firing = false;
        setInput(0, 0, 0, 0);
        listener.onStart();
    }

    /** Restores a checkpoint at the start of the saved wave. */
    void restoreRun(int score, int lives, int shield, int power, int bombs, int wave,
            boolean waveCleared, float savedWaveDelay, int kills, int shotsFired, int shotsHit,
            float elapsed, long seed) {
        random.setSeed(seed);
        clearEntities();
        mode = Mode.PLAYING;
        this.score = Math.max(0, score);
        this.lives = Math.max(1, Math.min(3, lives));
        this.shield = Math.max(0, Math.min(3, shield));
        this.power = Math.max(1, Math.min(5, power));
        this.bombs = Math.max(0, Math.min(3, bombs));
        this.kills = Math.max(0, kills);
        this.shotsFired = Math.max(0, shotsFired);
        this.shotsHit = Math.max(0, Math.min(shotsFired, shotsHit));
        this.elapsed = Math.max(0, elapsed);
        // A checkpoint taken while the cleared-wave banner is showing must resume
        // between waves, not replay and re-award the clear bonus.
        this.wave = waveCleared ? Math.max(0, wave) : Math.max(0, wave - 1);
        this.combo = 0;
        this.comboTimer = 0;
        this.playerX = WIDTH / 2f;
        this.playerY = HEIGHT - 160f;
        this.playerVx = this.playerVy = this.tilt = 0;
        this.invulnerable = 1.6f;
        this.shieldDelay = 3f;
        this.shieldRegenTimer = 0;
        this.fireCooldown = 0;
        this.shake = 0;
        this.waveBanner = 0;
        this.bossBanner = 0;
        this.clearing = true;
        this.waveDelay = waveCleared ? Math.max(.2f, Math.min(8f, savedWaveDelay)) : 1.4f;
        this.firing = false;
        setInput(0, 0, 0, 0);
    }

    void update(float dt) {
        dt = Math.max(0, Math.min(.05f, dt));
        if (mode == Mode.PLAYING) updatePlaying(dt);
        updateEffects(dt);
        if (shake > 0) shake = Math.max(0, shake - dt * 58f);
        if (waveBanner > 0) waveBanner = Math.max(0, waveBanner - dt);
        if (bossBanner > 0) bossBanner = Math.max(0, bossBanner - dt);
    }

    private void updatePlaying(float dt) {
        elapsed += dt;
        updatePlayer(dt);
        updateShield(dt);
        if (comboTimer > 0) {
            comboTimer -= dt;
            if (comboTimer <= 0) combo = 0;
        }
        fireCooldown -= dt;
        if (firing && fireCooldown <= 0 && mode == Mode.PLAYING) {
            fire();
            fireCooldown = Math.max(.072f, .118f - power * .009f);
        }
        updateShots(dt);
        updateEnemies(dt);
        updatePickups(dt);
        updateWave(dt);
    }

    private void updatePlayer(float dt) {
        float x = Math.abs(axisX) > .14f ? axisX : keyX;
        float y = Math.abs(axisY) > .14f ? axisY : keyY;
        float len = (float) Math.sqrt(x * x + y * y);
        if (len > 1f) {
            x /= len;
            y /= len;
        }
        float smoothing = Math.min(1f, dt * 17f);
        playerVx += (x * PLAYER_SPEED - playerVx) * smoothing;
        playerVy += (y * PLAYER_SPEED - playerVy) * smoothing;
        playerX += playerVx * dt;
        playerY += playerVy * dt;
        float left = 74f, right = WIDTH - 74f, top = 330f, bottom = HEIGHT - 68f;
        if (playerX < left) { playerX = left; playerVx = 0; }
        if (playerX > right) { playerX = right; playerVx = 0; }
        if (playerY < top) { playerY = top; playerVy = 0; }
        if (playerY > bottom) { playerY = bottom; playerVy = 0; }
        tilt += (playerVx / PLAYER_SPEED - tilt) * Math.min(1f, dt * 12f);
        if (invulnerable > 0) invulnerable = Math.max(0, invulnerable - dt);
    }

    private void updateShield(float dt) {
        if (shield >= 3) {
            shieldDelay = Math.max(0, shieldDelay - dt);
            return;
        }
        if (shieldDelay > 0) {
            shieldDelay = Math.max(0, shieldDelay - dt);
            return;
        }
        shieldRegenTimer += dt;
        if (shieldRegenTimer >= 4.2f) {
            shieldRegenTimer = 0;
            shield++;
            addRing(playerX, playerY, 50, .38f, 120, 0xff70f8d2, 4);
        }
    }

    private void fire() {
        float y = playerY - 54f;
        switch (power) {
            case 1:
                playerShot(playerX, y, 0, -1260, 6.4f, 1, 0);
                break;
            case 2:
                playerShot(playerX - 13, y, 0, -1280, 6.2f, 1, 0);
                playerShot(playerX + 13, y, 0, -1280, 6.2f, 1, 0);
                break;
            case 3:
                playerShot(playerX, y - 4, 0, -1340, 6.6f, 1, 0);
                playerShot(playerX - 23, y + 12, -.105f, -1260, 5.8f, 1, 0);
                playerShot(playerX + 23, y + 12, .105f, -1260, 5.8f, 1, 0);
                break;
            case 4:
                playerShot(playerX - 11, y - 4, 0, -1380, 6.4f, 1, 0);
                playerShot(playerX + 11, y - 4, 0, -1380, 6.4f, 1, 0);
                playerShot(playerX - 31, y + 14, -.15f, -1260, 5.6f, 1, 0);
                playerShot(playerX + 31, y + 14, .15f, -1260, 5.6f, 1, 0);
                break;
            default:
                playerShot(playerX, y - 8, 0, -1420, 7.4f, 2, 0);
                playerShot(playerX - 16, y, 0, -1360, 6.4f, 1, 0);
                playerShot(playerX + 16, y, 0, -1360, 6.4f, 1, 0);
                playerShot(playerX - 38, y + 17, -.19f, -1230, 5.4f, 1, 0);
                playerShot(playerX + 38, y + 17, .19f, -1230, 5.4f, 1, 0);
                break;
        }
        spawnSpark(playerX, y, 0xffecffff, 1);
        listener.onPlayerShot();
    }

    private void playerShot(float x, float y, float angle, float speed, float radius, int damage, int kind) {
        Shot shot = freeShot();
        if (shot == null) return;
        shot.x = x;
        shot.y = y;
        shot.vx = (float) Math.sin(angle) * speed;
        shot.vy = (float) Math.cos(angle) * speed;
        shot.radius = radius;
        shot.damage = damage;
        shot.friendly = true;
        shot.kind = kind;
        shot.life = 2.4f;
        shot.grazed = false;
        shotsFired++;
    }

    private void updateShots(float dt) {
        for (Shot shot : shots) {
            if (!shot.active) continue;
            shot.x += shot.vx * dt;
            shot.y += shot.vy * dt;
            shot.life -= dt;
            if (shot.life <= 0 || shot.y < -80 || shot.y > HEIGHT + 80
                    || shot.x < -80 || shot.x > WIDTH + 80) {
                shot.active = false;
                continue;
            }
            if (shot.friendly) {
                for (Enemy enemy : enemies) {
                    if (!enemy.active) continue;
                    float hit = enemy.radius + shot.radius;
                    if (distanceSq(shot.x, shot.y, enemy.x, enemy.y) <= hit * hit) {
                        shot.active = false;
                        shotsHit++;
                        hitEnemy(enemy, shot.damage, shot.x, shot.y);
                        break;
                    }
                }
            } else if (mode == Mode.PLAYING) {
                float hit = (shield > 0 ? SHIELD_RADIUS : PLAYER_RADIUS) + shot.radius;
                if (distanceSq(shot.x, shot.y, playerX, playerY) <= hit * hit) {
                    shot.active = false;
                    damagePlayer();
                } else if (!shot.grazed
                        && distanceSq(shot.x, shot.y, playerX, playerY) <= 58f * 58f) {
                    shot.grazed = true;
                    addScore(15);
                    comboTimer = Math.max(comboTimer, 1.4f);
                    spawnSpark(playerX + (shot.x - playerX) * .55f,
                            playerY + (shot.y - playerY) * .55f, 0xffb8fbff, 3);
                }
            }
        }
    }

    private void updateEnemies(float dt) {
        for (Enemy enemy : enemies) {
            if (!enemy.active) continue;
            enemy.time += dt;
            enemy.hitFlash = Math.max(0, enemy.hitFlash - dt);
            switch (enemy.type) {
                case SCOUT:
                    enemy.x = enemy.baseX + (float) Math.sin(enemy.phase + enemy.time * 1.55f) * enemy.sway;
                    enemy.y += enemy.vy * dt;
                    break;
                case DART:
                    enemy.x += enemy.vx * dt;
                    enemy.y += enemy.vy * dt;
                    break;
                case GUNNER:
                    updateGunner(enemy, dt);
                    break;
                case HEAVY:
                    updateHeavy(enemy, dt);
                    break;
                case BOSS:
                    updateBoss(enemy, dt);
                    break;
                default:
                    break;
            }
            if (!enemy.active) continue;
            if (enemy.y > HEIGHT + 150 || enemy.x < -240 || enemy.x > WIDTH + 240) {
                enemy.active = false;
                combo = 0;
                comboTimer = 0;
                continue;
            }
            if (mode != Mode.PLAYING) continue;
            float hit = enemy.radius + (shield > 0 ? SHIELD_RADIUS * .78f : PLAYER_RADIUS);
            if (distanceSq(enemy.x, enemy.y, playerX, playerY) <= hit * hit) {
                if (invulnerable > 0) {
                    // Spawn and bomb invulnerability should not turn ramming into
                    // free score/combo. Remove the contact enemy without credit.
                    if (enemy.type != BOSS) killEnemy(enemy, false);
                } else {
                    if (enemy.type != BOSS) killEnemy(enemy, true);
                    damagePlayer();
                }
            }
        }
    }

    private void updateGunner(Enemy enemy, float dt) {
        if (enemy.y < enemy.holdY) {
            enemy.y += enemy.vy * dt;
            enemy.x = enemy.baseX + (float) Math.sin(enemy.time * .8f) * 36;
        } else {
            enemy.holdTime -= dt;
            if (enemy.holdTime > 0) {
                enemy.x = enemy.baseX + (float) Math.sin(enemy.time * .9f) * 92;
                enemy.y = enemy.holdY + (float) Math.sin(enemy.time * 1.7f) * 8;
                enemy.shootTimer -= dt;
                if (enemy.shootTimer <= 0) {
                    aimedFan(enemy, 3, .12f, 310 + wave * 5, 8, 0xffffb15c);
                    enemy.shootTimer = Math.max(1.05f, 2.35f - wave * .055f);
                }
            } else {
                enemy.y += 330 * dt;
            }
        }
    }

    private void updateHeavy(Enemy enemy, float dt) {
        if (enemy.y < enemy.holdY) {
            enemy.y += enemy.vy * dt;
        } else {
            enemy.holdTime -= dt;
            if (enemy.holdTime > 0) {
                enemy.x = enemy.baseX + (float) Math.sin(enemy.time * .62f) * 150;
                enemy.y = enemy.holdY + (float) Math.sin(enemy.time * 1.2f) * 12;
                enemy.shootTimer -= dt;
                if (enemy.shootTimer <= 0) {
                    downFan(enemy, 5, .15f, 250 + wave * 4, 9, 0xffff8a58);
                    enemy.shootTimer = Math.max(1.3f, 2.5f - wave * .04f);
                }
            } else {
                enemy.y += 230 * dt;
            }
        }
    }

    private void updateBoss(Enemy boss, float dt) {
        if (!boss.entered) {
            boss.y += 155 * dt;
            if (boss.y >= 315) {
                boss.y = 315;
                boss.entered = true;
                boss.time = 0;
            }
            return;
        }
        boss.x = WIDTH / 2f + (float) Math.sin(boss.time * .58f) * WIDTH * .29f;
        boss.y = 315 + (float) Math.sin(boss.time * 1.15f) * 22;
        boss.shootTimer -= dt;
        if (boss.shootTimer > 0) return;
        float fraction = boss.hp / boss.maxHp;
        if (fraction > .66f) {
            aimedFan(boss, 7, .125f, 280 + wave * 3, 10, 0xffff7a68);
            boss.shootTimer = Math.max(1.0f, 1.55f - wave * .025f);
        } else if (fraction > .33f) {
            radial(boss, 14, 235 + wave * 2, 9, 0xffff8f64, .18f);
            boss.shootTimer = Math.max(.9f, 1.45f - wave * .025f);
        } else {
            aimedFan(boss, 3, .08f, 330, 10, 0xffff6c83);
            radial(boss, 10, 205, 8, 0xffffa76a, boss.time * .7f);
            boss.shootTimer = Math.max(.72f, 1.15f - wave * .02f);
        }
    }

    private void aimedFan(Enemy enemy, int count, float spread, float speed, float radius, int color) {
        float base = (float) Math.atan2(playerY - enemy.y, playerX - enemy.x);
        for (int i = 0; i < count; i++) {
            float offset = (i - (count - 1) / 2f) * spread;
            enemyShot(enemy.x, enemy.y + enemy.radius * .36f, base + offset, speed, radius, color);
        }
    }

    private void downFan(Enemy enemy, int count, float spread, float speed, float radius, int color) {
        for (int i = 0; i < count; i++) {
            float angle = (float) (Math.PI / 2.0 + (i - (count - 1) / 2f) * spread);
            enemyShot(enemy.x, enemy.y + enemy.radius * .3f, angle, speed, radius, color);
        }
    }

    private void radial(Enemy enemy, int count, float speed, float radius, int color, float offset) {
        for (int i = 0; i < count; i++) {
            double angle = offset + i * Math.PI * 2.0 / count;
            enemyShot(enemy.x, enemy.y, (float) angle, speed, radius, color);
        }
    }

    private void enemyShot(float x, float y, float angle, float speed, float radius, int color) {
        if (activeEnemyShots() > 260) return;
        Shot shot = freeShot();
        if (shot == null) return;
        shot.x = x;
        shot.y = y;
        // Enemy angles are measured from +X (atan2 convention), unlike the upward
        // player stream which uses a negative speed along +Y.
        shot.vx = (float) Math.cos(angle) * speed;
        shot.vy = (float) Math.sin(angle) * speed;
        shot.radius = radius;
        shot.damage = 1;
        shot.friendly = false;
        shot.kind = 1;
        shot.life = 6f;
        shot.color = color;
        shot.grazed = false;
        listener.onEnemyShot();
    }

    private void hitEnemy(Enemy enemy, int damage, float x, float y) {
        if (!enemy.active) return;
        enemy.hp -= damage;
        enemy.hitFlash = .11f;
        spawnSpark(x, y, 0xffd9ffff, 4);
        if (enemy.hp <= 0) killEnemy(enemy, true);
        else listener.onHit();
    }

    private void killEnemy(Enemy enemy, boolean scored) {
        if (!enemy.active) return;
        enemy.active = false;
        boolean boss = enemy.type == BOSS;
        int multiplier = multiplier();
        int gain = scored ? enemy.score * multiplier : 0;
        if (gain > 0) {
            addScore(gain);
            addFloater(enemy.x, enemy.y - 20, "+" + formatScore(gain),
                    multiplier >= 4 ? 0xffffe28a : 0xffb9fbff, multiplier >= 2 ? 27 : 23);
        }
        if (scored) {
            kills++;
            combo++;
            comboTimer = 3.1f;
        }
        spawnExplosion(enemy.x, enemy.y, boss);
        listener.onExplosion(boss);
        if (boss) {
            shake = 32;
            bossBanner = 0;
            addScore(1000 + wave * 350);
            for (int i = 0; i < 3; i++) {
                spawnPickup(enemy.x + (i - 1) * 110, enemy.y + 20, i);
            }
            // Let the final explosion breathe before the next wave begins.
            waveDelay = 2.8f;
        } else {
            float chance = enemy.type == HEAVY ? .55f : .14f;
            if (random.nextFloat() < chance) spawnPickup(enemy.x, enemy.y, randomPickup());
        }
    }

    private void damagePlayer() {
        if (mode != Mode.PLAYING || invulnerable > 0) return;
        combo = 0;
        comboTimer = 0;
        shake = Math.max(shake, 17);
        if (shield > 0) {
            shield--;
            shieldDelay = 5.5f;
            shieldRegenTimer = 0;
            invulnerable = 1.25f;
            listener.onShieldHit();
            addRing(playerX, playerY, 50, .42f, 190, 0xff78f7dc, 5);
            for (int i = 0; i < 22; i++) {
                spawnParticle(playerX, playerY,
                        (random.nextFloat() - .5f) * 650, (random.nextFloat() - .5f) * 650,
                        0xff8dffe4, .3f + random.nextFloat() * .4f, 2 + random.nextFloat() * 4,
                        0, -60);
            }
        } else {
            lives--;
            power = Math.max(1, power - 1);
            invulnerable = 2.8f;
            shieldDelay = 7f;
            shieldRegenTimer = 0;
            listener.onHurt();
            spawnExplosion(playerX, playerY, true);
            if (lives <= 0) gameOver();
        }
    }

    private void gameOver() {
        if (mode != Mode.PLAYING) return;
        mode = Mode.OVER;
        firing = false;
        playerVx = playerVy = 0;
        for (Shot shot : shots) if (shot.active && !shot.friendly) shot.active = false;
        for (Enemy enemy : enemies) enemy.active = false;
        shake = 36;
        listener.onGameOver();
    }

    private void updatePickups(float dt) {
        for (Pickup pickup : pickups) {
            if (!pickup.active) continue;
            pickup.time += dt;
            pickup.y += pickup.vy * dt;
            pickup.x = pickup.baseX + (float) Math.sin(pickup.phase + pickup.time * 2f) * 42;
            float dx = playerX - pickup.x;
            float dy = playerY - pickup.y;
            float dsq = dx * dx + dy * dy;
            if (dsq < 235f * 235f) {
                float len = Math.max(1e-3f, (float) Math.sqrt(dsq));
                pickup.x += dx / len * 340 * dt;
                pickup.y += dy / len * 340 * dt;
                pickup.baseX = pickup.x;
            }
            if (dsq < 68f * 68f) {
                pickup.active = false;
                applyPickup(pickup.kind, pickup.x, pickup.y);
            } else if (pickup.y > HEIGHT + 70) {
                pickup.active = false;
            }
        }
    }

    private void applyPickup(int kind, float x, float y) {
        int bonus = 0;
        if (kind == PICK_POWER) {
            if (power < 5) power++;
            else bonus = 900;
        } else if (kind == PICK_SHIELD) {
            if (shield < 3) shield++;
            else bonus = 600;
            shieldDelay = Math.min(shieldDelay, 2.5f);
        } else {
            if (bombs < 3) bombs++;
            else bonus = 600;
        }
        if (bonus > 0) addScore(bonus);
        listener.onPickup(kind);
        addRing(x, y, 34, .4f, 140, kind == PICK_POWER ? 0xff76e9ff
                : kind == PICK_SHIELD ? 0xff86ffcb : 0xffffdc76, 4);
        for (int i = 0; i < 18; i++) {
            spawnParticle(x, y, (random.nextFloat() - .5f) * 430,
                    (random.nextFloat() - .5f) * 430,
                    kind == PICK_POWER ? 0xff76e9ff : kind == PICK_SHIELD ? 0xff86ffcb : 0xffffdc76,
                    .22f + random.nextFloat() * .3f, 2 + random.nextFloat() * 3, 0, -70);
        }
    }

    private void updateWave(float dt) {
        int active = activeEnemies();
        if (active > 0) {
            clearing = false;
            return;
        }
        if (mode != Mode.PLAYING) return;
        if (!clearing) {
            clearing = true;
            waveDelay = Math.max(waveDelay, 2.1f);
            if (wave > 0) {
                int bonus = 180 + wave * 40;
                addScore(bonus);
                addFloater(WIDTH / 2f, HEIGHT * .42f, text("星区肃清  +", bonus),
                        0xff9bffcf, 30);
            }
        }
        waveDelay -= dt;
        if (waveDelay <= 0) {
            beginWave(wave + 1);
            clearing = false;
        }
    }

    private void beginWave(int next) {
        wave = next;
        waveBanner = 2.1f;
        listener.onWave(wave);
        if (wave % 5 == 0) {
            bossBanner = 3.3f;
            listener.onBoss();
            spawnBoss();
            return;
        }
        float speedScale = 1f + Math.min(.48f, (wave - 1) * .038f);
        switch ((wave - 1) % 4) {
            case 0:
                vWave(speedScale);
                break;
            case 1:
                sweepWave(speedScale);
                break;
            case 2:
                gunnerWave(speedScale);
                break;
            default:
                diveWave(speedScale);
                break;
        }
        if (wave >= 6 && wave % 2 == 0) spawnHeavy();
    }

    private void vWave(float speedScale) {
        for (int i = 0; i < 9; i++) {
            float x = WIDTH / 2f + (i - 4) * 94;
            float y = -150 - Math.abs(i - 4) * 46;
            Enemy enemy = spawn(SCOUT, x, y, 31, 1 + wave / 9, 80 + wave * 8);
            if (enemy != null) {
                enemy.vy = (170 + wave * 4) * speedScale;
                enemy.sway = 48;
                enemy.phase = i * .42f;
            }
        }
    }

    private void sweepWave(float speedScale) {
        for (int i = 0; i < 8; i++) {
            Enemy enemy = spawn(SCOUT, 220 + i * 205, -130 - i * 22, 31,
                    1 + wave / 8, 90 + wave * 8);
            if (enemy != null) {
                enemy.vy = (195 + wave * 5) * speedScale;
                enemy.sway = 120;
                enemy.phase = i * .62f;
            }
        }
        for (int i = 0; i < 2; i++) {
            Enemy dart = spawn(DART, 340 + i * 1240, -310 - i * 70, 27,
                    1 + wave / 8, 140);
            if (dart != null) {
                dart.vy = (390 + wave * 6) * speedScale;
                dart.vx = (i == 0 ? 1 : -1) * (100 + wave * 4);
            }
        }
    }

    private void gunnerWave(float speedScale) {
        for (int i = 0; i < 3; i++) {
            Enemy gunner = spawn(GUNNER, 430 + i * 530, -190 - i * 60, 48,
                    4 + wave / 3, 280 + wave * 18);
            if (gunner != null) {
                gunner.vy = 190 * speedScale;
                gunner.holdY = 205 + i * 62;
                gunner.holdTime = 6.5f;
                gunner.shootTimer = .9f + i * .45f;
            }
        }
        for (int i = 0; i < 4; i++) {
            Enemy scout = spawn(SCOUT, 250 + i * 475, -300 - i * 40, 31,
                    1 + wave / 9, 100);
            if (scout != null) {
                scout.vy = 210 * speedScale;
                scout.sway = 75;
                scout.phase = i * .8f;
            }
        }
    }

    private void diveWave(float speedScale) {
        for (int i = 0; i < 8; i++) {
            int column = i % 2;
            int row = i / 2;
            Enemy dart = spawn(DART, 500 + column * 920 + row * 42, -160 - row * 85, 28,
                    1 + wave / 7, 150);
            if (dart != null) {
                dart.vy = (380 + wave * 7) * speedScale;
                dart.vx = (column == 0 ? 1 : -1) * (55 + wave * 5);
            }
        }
        if (wave >= 3) {
            Enemy gunner = spawn(GUNNER, WIDTH / 2f, -350, 48, 4 + wave / 3, 300);
            if (gunner != null) {
                gunner.vy = 180;
                gunner.holdY = 230;
                gunner.holdTime = 6f;
                gunner.shootTimer = 1.4f;
            }
        }
    }

    private void spawnHeavy() {
        Enemy heavy = spawn(HEAVY, WIDTH / 2f, -360, 66, 10 + wave * 2, 700 + wave * 40);
        if (heavy != null) {
            heavy.vy = 130;
            heavy.holdY = 285;
            heavy.holdTime = 8.5f;
            heavy.shootTimer = 1.3f;
        }
    }

    private void spawnBoss() {
        Enemy boss = spawn(BOSS, WIDTH / 2f, -290, 138, 150 + wave * 18, 5000 + wave * 600);
        if (boss != null) {
            boss.entered = false;
            boss.vy = 145;
            boss.shootTimer = 1.6f;
        }
    }

    private Enemy spawn(int type, float x, float y, float radius, int hp, int score) {
        for (Enemy enemy : enemies) {
            if (enemy.active) continue;
            enemy.active = true;
            enemy.type = type;
            enemy.x = x;
            enemy.baseX = x;
            enemy.y = y;
            enemy.vx = 0;
            enemy.vy = 0;
            enemy.radius = radius;
            enemy.hp = hp;
            enemy.maxHp = hp;
            enemy.score = score;
            enemy.time = 0;
            enemy.phase = random.nextFloat() * 6.28f;
            enemy.sway = 0;
            enemy.shootTimer = 1.2f;
            enemy.hitFlash = 0;
            enemy.holdY = y;
            enemy.holdTime = 0;
            enemy.entered = false;
            return enemy;
        }
        return null;
    }

    private Shot freeShot() {
        for (Shot shot : shots) {
            if (!shot.active) {
                shot.active = true;
                return shot;
            }
        }
        return null;
    }

    private void spawnPickup(float x, float y, int kind) {
        for (Pickup pickup : pickups) {
            if (pickup.active) continue;
            pickup.active = true;
            pickup.kind = kind;
            pickup.x = x;
            pickup.baseX = x;
            pickup.y = y;
            pickup.vy = 125;
            pickup.phase = random.nextFloat() * 6.28f;
            pickup.time = 0;
            return;
        }
    }

    private int randomPickup() {
        float roll = random.nextFloat();
        return roll < .42f ? PICK_POWER : roll < .74f ? PICK_SHIELD : PICK_BOMB;
    }

    private void spawnExplosion(float x, float y, boolean big) {
        int count = big ? 74 : 24;
        for (int i = 0; i < count; i++) {
            float angle = random.nextFloat() * 6.283f;
            float speed = (big ? 180 : 90) + random.nextFloat() * (big ? 720 : 380);
            int color = i % 5 == 0 ? 0xfffff0b8 : i % 3 == 0 ? 0xffffa85e : 0xffff644f;
            spawnParticle(x, y, (float) Math.cos(angle) * speed, (float) Math.sin(angle) * speed,
                    color, (big ? .45f : .26f) + random.nextFloat() * (big ? .8f : .42f),
                    (big ? 3f : 2f) + random.nextFloat() * (big ? 9f : 5f),
                    i % 3 == 0 ? 1 : 0, big ? 260 : 170);
        }
        for (int i = 0; i < (big ? 20 : 6); i++) {
            spawnParticle(x + (random.nextFloat() - .5f) * (big ? 150 : 45),
                    y + (random.nextFloat() - .5f) * (big ? 130 : 35),
                    (random.nextFloat() - .5f) * 90, (random.nextFloat() - .5f) * 90,
                    0x662b2d44, .5f + random.nextFloat() * .8f,
                    12 + random.nextFloat() * (big ? 38 : 18), 2, -30);
        }
        addRing(x, y, big ? 85 : 32, big ? .75f : .36f, big ? 460 : 190,
                0xffffd478, big ? 10 : 5);
        if (big) addRing(x, y, 40, .5f, 340, 0xffffffff, 6);
        shake = Math.max(shake, big ? 22 : 7);
    }

    private void spawnSpark(float x, float y, int color, int count) {
        for (int i = 0; i < count; i++) {
            float angle = random.nextFloat() * 6.283f;
            float speed = 70 + random.nextFloat() * 260;
            spawnParticle(x, y, (float) Math.cos(angle) * speed, (float) Math.sin(angle) * speed,
                    color, .16f + random.nextFloat() * .3f, 1.4f + random.nextFloat() * 2.4f, 0, 120);
        }
    }

    private void spawnParticle(float x, float y, float vx, float vy, int color,
            float life, float size, int kind, float gravity) {
        for (Particle particle : particles) {
            if (particle.active) continue;
            particle.active = true;
            particle.x = x;
            particle.y = y;
            particle.vx = vx;
            particle.vy = vy;
            particle.color = color;
            particle.life = life;
            particle.maxLife = life;
            particle.size = size;
            particle.kind = kind;
            particle.gravity = gravity;
            return;
        }
    }

    private void addRing(float x, float y, float radius, float life, float grow, int color, float width) {
        for (Ring ring : rings) {
            if (ring.active) continue;
            ring.active = true;
            ring.x = x;
            ring.y = y;
            ring.radius = radius;
            ring.life = life;
            ring.maxLife = life;
            ring.grow = grow;
            ring.color = color;
            ring.width = width;
            return;
        }
    }

    private void addFloater(float x, float y, String text, int color, int size) {
        for (Floater floater : floaters) {
            if (floater.active) continue;
            floater.active = true;
            floater.x = Math.max(70, Math.min(WIDTH - 70, x));
            floater.y = Math.max(232, Math.min(HEIGHT - 80, y));
            floater.text = text;
            floater.color = color;
            floater.size = size;
            floater.life = 1.1f;
            floater.maxLife = 1.1f;
            return;
        }
    }

    private void updateEffects(float dt) {
        for (Particle particle : particles) {
            if (!particle.active) continue;
            particle.life -= dt;
            if (particle.life <= 0) {
                particle.active = false;
                continue;
            }
            particle.x += particle.vx * dt;
            particle.y += particle.vy * dt;
            particle.vy += particle.gravity * dt;
            particle.vx *= .992f;
        }
        for (Ring ring : rings) {
            if (!ring.active) continue;
            ring.life -= dt;
            if (ring.life <= 0) {
                ring.active = false;
                continue;
            }
            ring.radius += ring.grow * dt;
        }
        for (Floater floater : floaters) {
            if (!floater.active) continue;
            floater.life -= dt;
            if (floater.life <= 0) {
                floater.active = false;
                continue;
            }
            floater.y -= 55 * dt;
        }
    }

    private void clearEntities() {
        for (Enemy enemy : enemies) enemy.active = false;
        for (Shot shot : shots) shot.active = false;
        for (Pickup pickup : pickups) pickup.active = false;
        for (Particle particle : particles) particle.active = false;
        for (Ring ring : rings) ring.active = false;
        for (Floater floater : floaters) floater.active = false;
    }

    private int activeEnemies() {
        int count = 0;
        for (Enemy enemy : enemies) if (enemy.active) count++;
        return count;
    }

    private int activeEnemyShots() {
        int count = 0;
        for (Shot shot : shots) if (shot.active && !shot.friendly) count++;
        return count;
    }

    Enemy boss() {
        for (Enemy enemy : enemies) {
            if (enemy.active && enemy.type == BOSS) return enemy;
        }
        return null;
    }

    boolean waveCleared() {
        return clearing;
    }

    float waveDelay() {
        return waveDelay;
    }

    int multiplier() {
        return 1 + Math.min(7, combo / 4);
    }

    int accuracy() {
        return shotsFired == 0 ? 0 : Math.round(shotsHit * 100f / shotsFired);
    }

    private void addScore(int amount) {
        score = Math.max(0, score + amount);
    }

    private static float distanceSq(float x1, float y1, float x2, float y2) {
        float dx = x1 - x2;
        float dy = y1 - y2;
        return dx * dx + dy * dy;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private String text(String prefix, int value) {
        return prefix + formatScore(value);
    }

    static String formatScore(int value) {
        return String.format(Locale.US, "%,d", value);
    }


    static final class Enemy {
        boolean active;
        int type;
        float x, y, baseX, vx, vy, radius, phase, time, sway, holdY, holdTime, shootTimer, hitFlash;
        int hp, maxHp, score;
        boolean entered;
    }

    static final class Shot {
        boolean active, friendly, grazed;
        float x, y, vx, vy, radius, life;
        int damage, kind, color;
    }

    static final class Pickup {
        boolean active;
        int kind;
        float x, y, baseX, vy, phase, time;
    }

    static final class Particle {
        boolean active;
        float x, y, vx, vy, life, maxLife, size, gravity;
        int color, kind;
    }

    static final class Ring {
        boolean active;
        float x, y, radius, life, maxLife, grow, width;
        int color;
    }

    static final class Floater {
        boolean active;
        float x, y, life, maxLife;
        String text;
        int color, size;
    }
}
