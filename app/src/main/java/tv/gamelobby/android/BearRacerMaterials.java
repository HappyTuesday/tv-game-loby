package tv.gamelobby.android;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;

/** GPU objects are recreated for each EGL session and destroyed with its context. */
final class BearRacerMaterials {
    private BearRacerMaterials() { }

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
}
