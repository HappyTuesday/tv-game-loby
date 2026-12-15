package tv.gamelobby.android;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.util.Log;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;

/** GPU objects are recreated for each EGL session and destroyed with its context. */
final class BearRacerMaterials {
    static final int GL_ETC1_RGB8_OES = 0x8D64;
    static final int MAGIC_ETC1 = 0x45544331;

    private BearRacerMaterials() { }

    static int loadEtc1Atlas(Context context, String assetPath, boolean repeat, int neutralRgba) {
        int[] id = new int[1];
        try {
            String extensions = GLES20.glGetString(GLES20.GL_EXTENSIONS);
            if (!BearRacerPerf.has(extensions, "GL_OES_compressed_ETC1_RGB8_texture")) {
                throw new IOException("ETC1 compressed textures unavailable");
            }
            int[] maxLimit = new int[1];
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxLimit, 0);
            int maxSize = maxLimit[0] > 0 ? maxLimit[0] : 2048;
            try (InputStream raw = context.getAssets().open(assetPath)) {
                DataInputStream in = new DataInputStream(raw);
                int magic = in.readInt();
                if (magic != MAGIC_ETC1) throw new IOException("Invalid ETC1 atlas header");
                int width = Integer.reverseBytes(in.readInt());
                int height = Integer.reverseBytes(in.readInt());
                int levels = Integer.reverseBytes(in.readInt());
                if (width < 4 || height < 4 || width > maxSize || height > maxSize
                        || (width & (width - 1)) != 0 || (height & (height - 1)) != 0
                        || levels < 1 || levels > 14) {
                    throw new IOException("Invalid ETC1 atlas dimensions");
                }
                byte[] hash = new byte[32];
                in.readFully(hash);
                GLES20.glGenTextures(1, id, 0);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0]);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER,
                        levels > 1 ? GLES20.GL_LINEAR_MIPMAP_LINEAR : GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER,
                        GLES20.GL_LINEAR);
                int wrap = repeat ? GLES20.GL_REPEAT : GLES20.GL_CLAMP_TO_EDGE;
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrap);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrap);
                int w = width, h = height;
                byte[] chunk = null;
                ByteBuffer buf = null;
                for (int level = 0; level < levels; level++) {
                    int expected = Math.max(1, (w + 3) / 4) * Math.max(1, (h + 3) / 4) * 8;
                    int byteLen = Integer.reverseBytes(in.readInt());
                    if (byteLen != expected) throw new IOException("Corrupt ETC1 mip level " + level);
                    if (chunk == null || chunk.length < byteLen) {
                        chunk = new byte[byteLen];
                        buf = ByteBuffer.allocateDirect(byteLen);
                    }
                    in.readFully(chunk, 0, byteLen);
                    buf.clear();
                    buf.put(chunk, 0, byteLen);
                    buf.flip();
                    GLES20.glCompressedTexImage2D(GLES20.GL_TEXTURE_2D, level, GL_ETC1_RGB8_OES,
                            w, h, 0, byteLen, buf);
                    if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
                        throw new IOException("ETC1 upload failed at level " + level);
                    }
                    w = Math.max(1, w >> 1);
                    h = Math.max(1, h >> 1);
                }
                if (in.read() != -1) throw new IOException("Trailing ETC1 atlas data");
                applyAnisotropy(extensions);
                return id[0];
            }
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            GLES20.glDeleteTextures(1, id, 0);
            clearErrors();
            Log.w("BearRacer3D", "Optional ETC1 atlas unavailable (" + assetPath + "); using fallback", e);
            return createSolidTexture(neutralRgba);
        }
    }

    static int loadRgbaAsset(Context context, String assetPath, boolean repeat, int neutralRgba) {
        int[] id = new int[1];
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inScaled = false;
            options.inPremultiplied = false;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bitmap;
            try (InputStream stream = context.getAssets().open(assetPath)) {
                bitmap = BitmapFactory.decodeStream(stream, null, options);
            }
            if (bitmap == null) throw new IOException("Missing RGBA texture: " + assetPath);
            try {
                int w = bitmap.getWidth(), h = bitmap.getHeight();
                if (w < 4 || h < 4 || (w & (w - 1)) != 0 || (h & (h - 1)) != 0) {
                    throw new IOException("Non-POT RGBA texture: " + assetPath);
                }
                GLES20.glGenTextures(1, id, 0);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0]);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER,
                        GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER,
                        GLES20.GL_LINEAR);
                int wrap = repeat ? GLES20.GL_REPEAT : GLES20.GL_CLAMP_TO_EDGE;
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrap);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrap);
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0);
                if (GLES20.glGetError() != GLES20.GL_NO_ERROR) throw new IOException("RGBA upload failed");
                return id[0];
            } finally {
                bitmap.recycle();
            }
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            GLES20.glDeleteTextures(1, id, 0);
            clearErrors();
            Log.w("BearRacer3D", "Optional RGBA asset unavailable (" + assetPath + "); using fallback", e);
            return createSolidTexture(neutralRgba);
        }
    }

    private static int createSolidTexture(int rgba) {
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0]);
        ByteBuffer pixel = ByteBuffer.allocateDirect(4);
        pixel.put(new byte[]{
                (byte) ((rgba >> 24) & 255),
                (byte) ((rgba >> 16) & 255),
                (byte) ((rgba >> 8) & 255),
                (byte) (rgba & 255)
        });
        pixel.position(0);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixel);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        return id[0];
    }

    private static void applyAnisotropy(String extensions) {
        if (BearRacerPerf.has(extensions, "GL_EXT_texture_filter_anisotropic")) {
            float[] max = new float[1];
            GLES20.glGetFloatv(0x84ff, max, 0);
            if (max[0] >= 1) GLES20.glTexParameterf(GLES20.GL_TEXTURE_2D, 0x84fe, Math.min(4, max[0]));
            clearErrors();
        }
    }

    static int loadDetail(Context context, boolean normal) {
        int[] id = new int[1];
        try {
            return load(context, normal, id);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            GLES20.glDeleteTextures(1, id, 0);
            clearErrors();
            Log.w("BearRacer3D", "Optional detail texture unavailable; using neutral material", e);
            GLES20.glGenTextures(1, id, 0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0]);
            ByteBuffer pixel = ByteBuffer.allocateDirect(4);
            pixel.put(new byte[]{(byte)128, (byte)128, (byte)(normal ? 255 : 128), (byte)128});
            pixel.position(0);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixel);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            return id[0]; // Failure even here is a core GL failure, handled by the caller.
        }
    }

    private static int load(Context context, boolean normal, int[] id) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inScaled = false;
        options.inPremultiplied = false; // Alpha is scalar data, not transparency.
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bitmap;
        try (InputStream stream = context.getAssets().open(
                "bear-racer/surface-" + (normal ? "normal" : "detail") + ".png")) {
            bitmap = BitmapFactory.decodeStream(stream, null, options);
        }
        if (bitmap == null) throw new IOException("Missing surface detail texture");
        try {
            if (bitmap.getWidth() != 1024 || bitmap.getHeight() != 1024) {
                throw new IOException("Expected a 1024-square repeating detail texture");
            }
            GLES20.glGenTextures(1, id, 0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0]);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER,
                    GLES20.GL_LINEAR_MIPMAP_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER,
                    GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S,
                    GLES20.GL_REPEAT);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T,
                    GLES20.GL_REPEAT);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0);
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
            if (GLES20.glGetError() != GLES20.GL_NO_ERROR) throw new IOException("Texture upload failed");
            String extensions = GLES20.glGetString(GLES20.GL_EXTENSIONS);
            if (extensions != null && (" " + extensions + " ").contains(
                    " GL_EXT_texture_filter_anisotropic ")) {
                float[] max = new float[1];
                GLES20.glGetFloatv(0x84ff, max, 0);
                if (max[0] >= 1) GLES20.glTexParameterf(GLES20.GL_TEXTURE_2D,
                        0x84fe, Math.min(4, max[0]));
                clearErrors(); // An optional extension must not poison the next frame.
            }
            return id[0];
        } finally {
            bitmap.recycle();
        }
    }

    private static void clearErrors() {
        for (int i = 0; i < 16 && GLES20.glGetError() != GLES20.GL_NO_ERROR; i++) { }
    }

    static final class Shadow {
        final int framebuffer, texture, depth, size;

        private Shadow(int framebuffer, int texture, int depth, int size) {
            this.framebuffer = framebuffer;
            this.texture = texture;
            this.depth = depth;
            this.size = size;
        }

        static Shadow create() {
            int[] precision = new int[1], range = new int[2], limit = new int[1];
            GLES20.glGetShaderPrecisionFormat(GLES20.GL_FRAGMENT_SHADER, GLES20.GL_HIGH_FLOAT,
                    range, 0, precision, 0);
            if (precision[0] < 23) return null;
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, limit, 0);
            int max = limit[0];
            GLES20.glGetIntegerv(GLES20.GL_MAX_RENDERBUFFER_SIZE, limit, 0);
            max = Math.min(max, limit[0]);
            for (int size = max >= 2048 ? 2048 : 1024; size >= 1024 && size <= max; size /= 2) {
                Shadow result = allocate(size);
                if (result != null) return result;
            }
            Log.w("BearRacer3D", "Shadow target unavailable; using soft contact shadows");
            return null;
        }

        void release() {
            GLES20.glDeleteFramebuffers(1, new int[]{framebuffer}, 0);
            GLES20.glDeleteTextures(1, new int[]{texture}, 0);
            GLES20.glDeleteRenderbuffers(1, new int[]{depth}, 0);
        }

        private static Shadow allocate(int size) {
            int[] f = new int[1], t = new int[1], d = new int[1];
            boolean complete = false;
            try {
                GLES20.glGenTextures(1, t, 0);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0]);
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, size, size,
                        0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER,
                        GLES20.GL_NEAREST);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER,
                        GLES20.GL_NEAREST);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S,
                        GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T,
                        GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glGenRenderbuffers(1, d, 0);
                GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, d[0]);
                GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER,
                        GLES20.GL_DEPTH_COMPONENT16, size, size);
                GLES20.glGenFramebuffers(1, f, 0);
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f[0]);
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                        GLES20.GL_TEXTURE_2D, t[0], 0);
                GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER,
                        GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, d[0]);
                complete = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
                        == GLES20.GL_FRAMEBUFFER_COMPLETE;
                if (GLES20.glGetError() != GLES20.GL_NO_ERROR) complete = false;
                return complete ? new Shadow(f[0], t[0], d[0], size) : null;
            } finally {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
                GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, 0);
                if (!complete) {
                    GLES20.glDeleteFramebuffers(1, f, 0);
                    GLES20.glDeleteTextures(1, t, 0);
                    GLES20.glDeleteRenderbuffers(1, d, 0);
                    // Optional target failure must not poison the main render pass.
                    for (int i = 0; i < 16 && GLES20.glGetError() != GLES20.GL_NO_ERROR; i++) { }
                }
            }
        }
    }

    /** Low-resolution selective emissive Bloom targets (960x540 -> 480x270 ping-pong, ~4 MiB). */
    static final class Bloom {
        static final int SCENE_W = 960, SCENE_H = 540;
        static final int BLUR_W = 480, BLUR_H = 270;
        final int sceneFb, sceneTex, sceneDepth;
        final int pingFb, pingTex;
        final int pongFb, pongTex;

        private Bloom(int sceneFb, int sceneTex, int sceneDepth,
                int pingFb, int pingTex, int pongFb, int pongTex) {
            this.sceneFb = sceneFb;
            this.sceneTex = sceneTex;
            this.sceneDepth = sceneDepth;
            this.pingFb = pingFb;
            this.pingTex = pingTex;
            this.pongFb = pongFb;
            this.pongTex = pongTex;
        }

        static Bloom create() {
            int[] limit = new int[1];
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, limit, 0);
            int max = limit[0];
            GLES20.glGetIntegerv(GLES20.GL_MAX_RENDERBUFFER_SIZE, limit, 0);
            max = Math.min(max, limit[0]);
            if (max < SCENE_W) return null;
            int[] fbs = new int[3], texs = new int[3], dep = new int[1];
            boolean ok = false;
            try {
                GLES20.glGenFramebuffers(3, fbs, 0);
                GLES20.glGenTextures(3, texs, 0);
                GLES20.glGenRenderbuffers(1, dep, 0);

                // Target 0: 960x540 emissive + depth occlusion
                setupLinearColorTexture(texs[0], SCENE_W, SCENE_H);
                GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, dep[0]);
                GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER,
                        GLES20.GL_DEPTH_COMPONENT16, SCENE_W, SCENE_H);
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbs[0]);
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                        GLES20.GL_TEXTURE_2D, texs[0], 0);
                GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT,
                        GLES20.GL_RENDERBUFFER, dep[0]);
                if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
                        != GLES20.GL_FRAMEBUFFER_COMPLETE) return null;

                // Target 1 & 2: 480x270 ping-pong blur
                for (int i = 1; i <= 2; i++) {
                    setupLinearColorTexture(texs[i], BLUR_W, BLUR_H);
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbs[i]);
                    GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                            GLES20.GL_TEXTURE_2D, texs[i], 0);
                    if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
                            != GLES20.GL_FRAMEBUFFER_COMPLETE) return null;
                }
                ok = GLES20.glGetError() == GLES20.GL_NO_ERROR;
                return ok ? new Bloom(fbs[0], texs[0], dep[0], fbs[1], texs[1], fbs[2], texs[2]) : null;
            } catch (RuntimeException | OutOfMemoryError e) {
                Log.w("BearRacer3D", "Optional Bloom target unavailable; skipping Bloom", e);
                return null;
            } finally {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
                GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, 0);
                if (!ok) {
                    GLES20.glDeleteFramebuffers(3, fbs, 0);
                    GLES20.glDeleteTextures(3, texs, 0);
                    GLES20.glDeleteRenderbuffers(1, dep, 0);
                    clearErrors();
                }
            }
        }

        private static void setupLinearColorTexture(int tex, int w, int h) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        }

        void release() {
            GLES20.glDeleteFramebuffers(3, new int[]{sceneFb, pingFb, pongFb}, 0);
            GLES20.glDeleteTextures(3, new int[]{sceneTex, pingTex, pongTex}, 0);
            GLES20.glDeleteRenderbuffers(1, new int[]{sceneDepth}, 0);
        }
    }
}
