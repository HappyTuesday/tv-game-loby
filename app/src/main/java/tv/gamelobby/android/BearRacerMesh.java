package tv.gamelobby.android;

import android.opengl.GLES20;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Arrays;

/** Position, normal, colour/emission and surface(kind, roughness, metal, scale). */
final class BearRacerMesh {
    static final int FLOATS = 14, STRIDE = FLOATS * 4;
    static final int PAINT = 0, ROAD = 1, STONE = 2, WOOD = 3, WATER = 4;
    static final int FUR = 5, RUBBER = 6, METAL = 7, GROUND = 8, CONTACT = 9;
    private final int buffer;
    private final int count;

    BearRacerMesh(float[] vertices) {
        count = vertices.length / FLOATS;
        FloatBuffer data = ByteBuffer.allocateDirect(vertices.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        data.put(vertices).position(0);
        int[] ids = new int[1];
        GLES20.glGenBuffers(1, ids, 0);
        buffer = ids[0];
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, vertices.length * 4, data,
                GLES20.GL_STATIC_DRAW);
    }

    void draw(int position, int normal, int color, int surface) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer);
        GLES20.glVertexAttribPointer(position, 3, GLES20.GL_FLOAT, false, STRIDE, 0);
        GLES20.glVertexAttribPointer(normal, 3, GLES20.GL_FLOAT, false, STRIDE, 12);
        GLES20.glVertexAttribPointer(color, 4, GLES20.GL_FLOAT, false, STRIDE, 24);
        GLES20.glVertexAttribPointer(surface, 4, GLES20.GL_FLOAT, false, STRIDE, 40);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, count);
    }

    void drawDepth(int position) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer);
        GLES20.glVertexAttribPointer(position, 3, GLES20.GL_FLOAT, false, STRIDE, 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, count);
    }

    void release() {
        GLES20.glDeleteBuffers(1, new int[]{buffer}, 0);
    }

    int bufferId() { return buffer; }

    static BearRacerMesh load(InputStream stream) throws IOException {
        DataInputStream input = new DataInputStream(stream);
        int magic = input.readInt();
        if (magic != 0x42524d31 && magic != 0x42524d32) {
            throw new IOException("Invalid racer mesh");
        }
        int count = Integer.reverseBytes(input.readInt());
        if (count < 3 || count > 60000 || count % 3 != 0) {
            throw new IOException("Invalid racer vertex count");
        }
        float[] data = new float[count * FLOATS];
        int stored = magic == 0x42524d31 ? 10 : FLOATS;
        for (int v = 0; v < count; v++) {
            for (int i = 0; i < stored; i++) {
                float value = Float.intBitsToFloat(Integer.reverseBytes(input.readInt()));
                if (!Float.isFinite(value)) throw new IOException("Non-finite racer vertex");
                data[v * FLOATS + i] = value;
            }
            if (stored == 10) {
                data[v * FLOATS + 11] = .65f;
                data[v * FLOATS + 13] = 1;
            }
        }
        if (input.read() != -1) throw new IOException("Unexpected racer mesh data");
        return new BearRacerMesh(data);
    }

    static final class Builder {
        private float[] data = new float[8192];
        private int size;
        private int kind = PAINT;
        private float roughness = .72f, metallic, scale = 1;

        void surface(int kind, float roughness, float metallic, float scale) {
            this.kind = kind;
            this.roughness = roughness;
            this.metallic = metallic;
            this.scale = scale;
        }

        private void vertex(float x, float y, float z, float nx, float ny, float nz,
                int color, float glow) {
            if (size + FLOATS > data.length) data = Arrays.copyOf(data, data.length * 2);
            data[size++] = x; data[size++] = y; data[size++] = z;
            data[size++] = nx; data[size++] = ny; data[size++] = nz;
            data[size++] = ((color >> 16) & 255) / 255f;
            data[size++] = ((color >> 8) & 255) / 255f;
            data[size++] = (color & 255) / 255f;
            data[size++] = glow;
            data[size++] = kind; data[size++] = roughness;
            data[size++] = metallic; data[size++] = scale;
        }

        void triangle(float ax, float ay, float az, float bx, float by, float bz,
                float cx, float cy, float cz, int color, float glow) {
            float ux = bx - ax, uy = by - ay, uz = bz - az;
            float vx = cx - ax, vy = cy - ay, vz = cz - az;
            float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
            float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (length < .00001f) return;
            nx /= length; ny /= length; nz /= length;
            vertex(ax, ay, az, nx, ny, nz, color, glow);
            vertex(bx, by, bz, nx, ny, nz, color, glow);
            vertex(cx, cy, cz, nx, ny, nz, color, glow);
        }

        void quad(float ax, float ay, float az, float bx, float by, float bz,
                float cx, float cy, float cz, float dx, float dy, float dz,
                int color, float glow) {
            triangle(ax, ay, az, bx, by, bz, cx, cy, cz, color, glow);
            triangle(ax, ay, az, cx, cy, cz, dx, dy, dz, color, glow);
        }

        void box(float x, float y, float z, float w, float h, float d, int c) {
            float a = x - w / 2, b = x + w / 2, top = y + h;
            float near = z - d / 2, far = z + d / 2;
            quad(a,y,near, a,top,near, b,top,near, b,y,near, c,0);
            quad(b,y,far, b,top,far, a,top,far, a,y,far, c,0);
            quad(a,y,far, a,top,far, a,top,near, a,y,near, c,0);
            quad(b,y,near, b,top,near, b,top,far, b,y,far, c,0);
            quad(a,top,near, a,top,far, b,top,far, b,top,near, c,0);
            quad(a,y,far, a,y,near, b,y,near, b,y,far, c,0);
        }

        void cone(float x, float y, float z, float radius, float height, int color,
                int sides) {
            for (int i = 0; i < sides; i++) {
                double a = i * Math.PI * 2 / sides, b = (i + 1) * Math.PI * 2 / sides;
                float ax = x + (float) Math.cos(a) * radius;
                float az = z + (float) Math.sin(a) * radius;
                float bx = x + (float) Math.cos(b) * radius;
                float bz = z + (float) Math.sin(b) * radius;
                triangle(ax,y,az, x,y+height,z, bx,y,bz, color,0);
                triangle(x,y,z, ax,y,az, bx,y,bz, color,0);
            }
        }

        void frustum(float x,float y,float z,float bottom,float top,float height,
                int color,int sides) {
            for(int i=0;i<sides;i++) {
                double a=i*Math.PI*2/sides,b=(i+1)*Math.PI*2/sides;
                float ca=(float)Math.cos(a),sa=(float)Math.sin(a);
                float cb=(float)Math.cos(b),sb=(float)Math.sin(b);
                quad(x+ca*bottom,y,z+sa*bottom,x+ca*top,y+height,z+sa*top,
                        x+cb*top,y+height,z+sb*top,x+cb*bottom,y,z+sb*bottom,color,0);
                triangle(x,y,z,x+ca*bottom,y,z+sa*bottom,
                        x+cb*bottom,y,z+sb*bottom,color,0);
                triangle(x,y+height,z,x+cb*top,y+height,z+sb*top,
                        x+ca*top,y+height,z+sa*top,color,0);
            }
        }

        void ellipsoid(float x,float y,float z,float rx,float ry,float rz,
                int color,int sides,int rings) {
            for(int j=0;j<rings;j++) for(int i=0;i<sides;i++) {
                sphereVertex(x,y,z,rx,ry,rz,i,j,sides,rings,color);
                sphereVertex(x,y,z,rx,ry,rz,i+1,j,sides,rings,color);
                sphereVertex(x,y,z,rx,ry,rz,i+1,j+1,sides,rings,color);
                sphereVertex(x,y,z,rx,ry,rz,i,j,sides,rings,color);
                sphereVertex(x,y,z,rx,ry,rz,i+1,j+1,sides,rings,color);
                sphereVertex(x,y,z,rx,ry,rz,i,j+1,sides,rings,color);
            }
        }

        private void sphereVertex(float x,float y,float z,float rx,float ry,float rz,
                int i,int j,int sides,int rings,int color) {
            double a=i*Math.PI*2/sides, b=j*Math.PI/rings-Math.PI/2;
            float dx=(float)(Math.cos(a)*Math.cos(b)),dy=(float)Math.sin(b);
            float dz=(float)(Math.sin(a)*Math.cos(b));
            float nx=dx/rx,ny=dy/ry,nz=dz/rz;
            float length=(float)Math.sqrt(nx*nx+ny*ny+nz*nz);
            vertex(x+dx*rx,y+dy*ry,z+dz*rz,nx/length,ny/length,nz/length,color,0);
        }

        void beam(float ax, float ay, float az, float bx, float by, float bz,
                float width, int color) {
            // Crossing ribbons have volume from every camera direction.
            quad(ax-width,ay,az, bx-width,by,bz, bx+width,by,bz,
                    ax+width,ay,az, color,0);
            quad(ax,ay-width,az, bx,by-width,bz, bx,by+width,bz,
                    ax,ay+width,az, color,0);
        }

        float[] array() { return Arrays.copyOf(data, size); }
        BearRacerMesh upload() { return new BearRacerMesh(array()); }
    }
}
