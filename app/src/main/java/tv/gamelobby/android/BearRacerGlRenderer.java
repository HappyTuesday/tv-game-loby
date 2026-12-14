package tv.gamelobby.android;

import android.content.Context;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.util.Log;

import java.io.InputStream;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** GL owns GPU resources; UI owns rules. Only bounded snapshots cross threads. */
final class BearRacerGlRenderer implements GLSurfaceView.Renderer {
    private static final String TAG = "BearRacer3D";
    private static final String VERTEX =
            "uniform mat4 uVP,uModel; uniform vec3 uEye; " +
            "attribute vec3 aPosition,aNormal; attribute vec4 aColor; " +
            "varying vec3 vColor; varying float vDistance; uniform float uAmbient;" +
            "void main(){vec4 world=uModel*vec4(aPosition,1.0);" +
            "vec3 n=normalize(mat3(uModel)*aNormal);" +
            "float diffuse=max(dot(n,normalize(vec3(-0.45,0.85,-0.35))),0.0);" +
            "float lighting=uAmbient+(1.0-uAmbient)*diffuse;" +
            "vColor=aColor.rgb*mix(lighting,1.12,aColor.a);" +
            "vDistance=distance(world.xyz,uEye);" +
            "gl_Position=uVP*world;}";
    private static final String FRAGMENT =
            "precision mediump float; varying vec3 vColor; varying float vDistance;" +
            "uniform vec3 uFog; void main(){" +
            "float fog=smoothstep(75.0,310.0,vDistance);" +
            "gl_FragColor=vec4(mix(vColor,uFog,fog),1.0);}";
    private static final String SKY_VERTEX =
            "attribute vec3 aPosition; varying vec2 vUV;" +
            "void main(){vUV=aPosition.xy*0.5+0.5;gl_Position=vec4(aPosition.xy,1.0,1.0);}";
    private static final String SKY_FRAGMENT =
            "precision mediump float; varying vec2 vUV; uniform vec3 uSky,uFog;" +
            "uniform float uNight,uDark; void main(){" +
            "vec3 c=mix(uFog,uSky,smoothstep(0.30,1.0,vUV.y));" +
            "float d=length((vUV-vec2(0.77,0.78))*vec2(1.78,1.0));" +
            "vec3 sun=mix(vec3(1.0,0.89,0.65),vec3(0.82,0.88,1.0),uNight);" +
            "c=mix(c,sun,exp(-d*12.0)*0.24+(1.0-smoothstep(0.019,0.025,d))*0.7);" +
            "gl_FragColor=vec4(c*(1.0-uDark*0.72),1.0);}";

    private final Context context;
    private final Frame pending = new Frame();
    private final Frame frame = new Frame();
    private final float[] projection = new float[16], view = new float[16];
    private final float[] vp = new float[16], model = new float[16];
    private final float[] projected = new float[4], anchor = new float[4];
    private BearRacerMesh[] chunks;
    private BearRacerMesh racer, honey, shadow, skyMesh;
    private final BearRacerMesh[] obstacles = new BearRacerMesh[4];
    private int courseLevel = -1;
    private int program, position, normal, color, vpUniform, modelUniform;
    private int eyeUniform, fogUniform, ambientUniform;
    private int skyProgram, skyPosition, skyColorUniform, skyFogUniform;
    private int skyNightUniform, skyDarkUniform;
    private int width, height;
    private float cameraX, cameraY, cameraDistance, fov = 56, tunnelLight;
    private boolean cameraSet;
    private long lastNanos;
    volatile boolean ready, failed;
    volatile float playerScreenX = 960, playerScreenY = 970;

    BearRacerGlRenderer(Context context) {
        this.context = context.getApplicationContext();
    }

    void publish(BearRacerBoard board, int phase, int selectedLevel) {
        synchronized (pending) {
            pending.level = phase == 0 ? selectedLevel : board.level();
            pending.distance = phase == 0 ? 0 : board.distance();
            pending.x = board.playerX();
            pending.speed = board.speed();
            pending.steer = board.lateralVelocity();
            pending.time = board.time();
            pending.boost = board.boosting();
            pending.crash = board.crashTimer();
            pending.brake = board.throttle() < 0;
            pending.phase = phase;
            pending.obstacleCount = Math.min(board.obstacleCount(), Frame.CAPACITY);
            for (int i = 0; i < pending.obstacleCount; i++) {
                pending.obstacleZ[i] = board.obstacleZ(i);
                pending.obstacleLane[i] = board.obstacleLane(i);
                pending.obstacleType[i] = board.obstacleType(i);
                pending.obstacleGone[i] = board.obstacleGone(i);
            }
            pending.pickupCount = Math.min(board.pickupCount(), Frame.CAPACITY);
            for (int i = 0; i < pending.pickupCount; i++) {
                pending.pickupZ[i] = board.pickupZ(i);
                pending.pickupLane[i] = board.pickupLane(i);
                pending.pickupGone[i] = board.pickupTaken(i);
            }
        }
    }

    @Override public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        ready = false;
        cameraSet = false;
        lastNanos = 0;
        chunks = null;
        courseLevel = -1;
        try {
            program = GLES20.glCreateProgram();
            GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX));
            GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT));
            GLES20.glLinkProgram(program);
            int[] status = new int[1];
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0);
            if (status[0] == 0) throw new IllegalStateException(GLES20.glGetProgramInfoLog(program));
            position = GLES20.glGetAttribLocation(program, "aPosition");
            normal = GLES20.glGetAttribLocation(program, "aNormal");
            color = GLES20.glGetAttribLocation(program, "aColor");
            vpUniform = GLES20.glGetUniformLocation(program, "uVP");
            modelUniform = GLES20.glGetUniformLocation(program, "uModel");
            eyeUniform = GLES20.glGetUniformLocation(program, "uEye");
            fogUniform = GLES20.glGetUniformLocation(program, "uFog");
            ambientUniform = GLES20.glGetUniformLocation(program, "uAmbient");
            skyProgram = GLES20.glCreateProgram();
            GLES20.glAttachShader(skyProgram, shader(GLES20.GL_VERTEX_SHADER, SKY_VERTEX));
            GLES20.glAttachShader(skyProgram, shader(GLES20.GL_FRAGMENT_SHADER, SKY_FRAGMENT));
            GLES20.glLinkProgram(skyProgram);
            GLES20.glGetProgramiv(skyProgram, GLES20.GL_LINK_STATUS, status, 0);
            if (status[0] == 0) throw new IllegalStateException(GLES20.glGetProgramInfoLog(skyProgram));
            skyPosition = GLES20.glGetAttribLocation(skyProgram,"aPosition");
            skyColorUniform = GLES20.glGetUniformLocation(skyProgram,"uSky");
            skyFogUniform = GLES20.glGetUniformLocation(skyProgram,"uFog");
            skyNightUniform = GLES20.glGetUniformLocation(skyProgram,"uNight");
            skyDarkUniform = GLES20.glGetUniformLocation(skyProgram,"uDark");
            BearRacerMesh.Builder sky = new BearRacerMesh.Builder();
            sky.quad(-1,-1,0,1,-1,0,1,1,0,-1,1,0,0xffffff,1);
            skyMesh = sky.upload();
            try (InputStream input = context.getAssets().open("bear-racer/racer.brm")) {
                racer = BearRacerMesh.load(input);
            }
            createObjects();
            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glDisable(GLES20.GL_CULL_FACE);
            GLES20.glDisable(GLES20.GL_BLEND);
            checkGl();
        } catch (Exception | OutOfMemoryError e) {
            fail(e);
        }
    }

    private static int shader(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] status = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) throw new IllegalStateException(GLES20.glGetShaderInfoLog(shader));
        return shader;
    }

    @Override public void onSurfaceChanged(GL10 unused, int width, int height) {
        this.width = width;
        this.height = height;
        GLES20.glViewport(0, 0, width, height);
    }

    @Override public void onDrawFrame(GL10 unused) {
        if (failed || width == 0 || height == 0) return;
        synchronized (pending) { frame.copy(pending); }
        try {
            if (frame.level != courseLevel) loadCourse(frame.level);
            long now = System.nanoTime();
            float dt = lastNanos == 0 ? 1f/60 : Math.min(.05f, (now-lastNanos)/1e9f);
            lastNanos = now;
            drawWorld(dt);
            checkGl();
        } catch (RuntimeException | OutOfMemoryError e) {
            fail(e);
        }
    }

    private void loadCourse(int level) {
        if (chunks != null) for (BearRacerMesh chunk : chunks) chunk.release();
        int count = (int) Math.ceil((BearRacerBoard.goal(level)+360)/BearRacerCourse.CHUNK);
        chunks = new BearRacerMesh[count];
        for (int i = 0; i < count; i++) chunks[i] = BearRacerCourse.build(level, i);
        courseLevel = level;
        cameraSet = false;
    }

    private void drawWorld(float dt) {
        float distance = frame.distance;
        float carZ = distance + BearRacerBoard.PLAYER_DEPTH;
        float carX = BearRacerCourse.center(frame.level, carZ)
                + frame.x * BearRacerBoard.ROAD_HALF_WIDTH;
        float carY = BearRacerCourse.height(carZ);
        float targetX = BearRacerCourse.center(frame.level, distance) + frame.x * 3.3f;
        float targetY = carY + 4.3f;
        if (!cameraSet || Math.abs(cameraDistance-distance)>12) {
            cameraX = targetX; cameraY = targetY;
            cameraDistance = distance; cameraSet = true;
        }
        cameraX = damp(cameraX,targetX,6.5f,dt);
        cameraY = damp(cameraY,targetY,7,dt);
        cameraDistance = distance; // forward travel never lags behind the collider
        fov = damp(fov,frame.boost ? 62 : 56,3.5f,dt);
        float tunnel = BearRacerBoard.zoneAt(frame.level, distance)
                == BearRacerBoard.Zone.TUNNEL ? 1 : 0;
        tunnelLight = damp(tunnelLight,tunnel,2.4f,dt);
        int sky = BearRacerCourse.SKY[frame.level], fog = BearRacerCourse.FOG[frame.level];
        GLES20.glClearColor(channel(sky,16)*(1-.75f*tunnelLight),
                channel(sky,8)*(1-.75f*tunnelLight),
                channel(sky,0)*(1-.72f*tunnelLight),1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glUseProgram(skyProgram);
        GLES20.glUniform3f(skyColorUniform,channel(sky,16),channel(sky,8),channel(sky,0));
        GLES20.glUniform3f(skyFogUniform,channel(fog,16),channel(fog,8),channel(fog,0));
        GLES20.glUniform1f(skyNightUniform,frame.level==3?1:0);
        GLES20.glUniform1f(skyDarkUniform,tunnelLight);
        GLES20.glEnableVertexAttribArray(skyPosition);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, skyMesh.bufferId());
        GLES20.glVertexAttribPointer(skyPosition,3,GLES20.GL_FLOAT,false,40,0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,6);
        GLES20.glDisableVertexAttribArray(skyPosition);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        Matrix.perspectiveM(projection,0,fov,(float)width/height,.35f,390);
        float lookZ = distance+25;
        float lookX = BearRacerCourse.center(frame.level,lookZ)+frame.x*1.7f;
        float bump = frame.crash > 0 ? (float)Math.sin(frame.time*60)*frame.crash*.07f : 0;
        // Course +X means driver's right and +Z means forward. Mirror into
        // OpenGL's right-handed view so pressing RIGHT also moves screen-right.
        Matrix.setLookAtM(view,0,-cameraX-bump,cameraY,distance-9,
                -lookX,carY+.9f,lookZ,0,1,0);
        Matrix.scaleM(view,0,-1,1,1);
        Matrix.multiplyMM(vp,0,projection,0,view,0);
        GLES20.glUseProgram(program);
        GLES20.glEnableVertexAttribArray(position);
        GLES20.glEnableVertexAttribArray(normal);
        GLES20.glEnableVertexAttribArray(color);
        GLES20.glUniformMatrix4fv(vpUniform,1,false,vp,0);
        GLES20.glUniform3f(eyeUniform,cameraX,cameraY,distance-9);
        GLES20.glUniform3f(fogUniform,channel(fog,16)*(1-.60f*tunnelLight),
                channel(fog,8)*(1-.60f*tunnelLight),channel(fog,0)*(1-.58f*tunnelLight));
        GLES20.glUniform1f(ambientUniform,(frame.level==3?.65f:.66f)-.28f*tunnelLight);
        Matrix.setIdentityM(model,0);
        GLES20.glUniformMatrix4fv(modelUniform,1,false,model,0);
        int first = Math.max(0,(int)(distance-30)/BearRacerCourse.CHUNK);
        int last = Math.min(chunks.length-1,(int)(distance+330)/BearRacerCourse.CHUNK);
        for(int i=first;i<=last;i++) chunks[i].draw(position,normal,color);
        for(int i=0;i<frame.obstacleCount;i++) {
            float z=frame.obstacleZ[i];
            if(frame.obstacleGone[i] || z<distance-4 || z>distance+290) continue;
            float x=BearRacerCourse.center(frame.level,z)+frame.obstacleLane[i]*6;
            object(shadow,x,BearRacerCourse.height(z)+.025f,z,0,1.2f,.7f,1.1f);
            object(obstacles[frame.obstacleType[i]],x,BearRacerCourse.height(z),z,
                    tangent(frame.level,z),1,1,1);
        }
        for(int i=0;i<frame.pickupCount;i++) {
            float z=frame.pickupZ[i];
            if(frame.pickupGone[i] || z<distance-4 || z>distance+250) continue;
            float x=BearRacerCourse.center(frame.level,z)+frame.pickupLane[i]*6;
            object(shadow,x,BearRacerCourse.height(z)+.025f,z,0,.6f,.4f,.6f);
            object(honey,x,BearRacerCourse.height(z)+.65f
                    +(float)Math.sin(frame.time*3+i)*.10f,z,frame.time*35,1,1,1);
        }
        object(shadow,carX,carY+.024f,carZ,0,1.15f,1,1.9f);
        Matrix.setIdentityM(model,0);
        Matrix.translateM(model,0,carX,carY,carZ);
        Matrix.rotateM(model,0,tangent(frame.level,carZ)+frame.steer*5.5f,0,1,0);
        Matrix.rotateM(model,0,-frame.steer*2.2f,0,0,1);
        if(frame.crash>0) Matrix.rotateM(model,0,
                (float)Math.sin(frame.crash*7)*frame.crash*12,0,1,0);
        GLES20.glUniformMatrix4fv(modelUniform,1,false,model,0);
        racer.draw(position,normal,color);
        anchor[0]=carX; anchor[1]=carY; anchor[2]=carZ; anchor[3]=1;
        Matrix.multiplyMV(projected,0,vp,0,anchor,0);
        if(projected[3]>.01f) {
            playerScreenX=(projected[0]/projected[3]+1)*960;
            playerScreenY=(1-projected[1]/projected[3])*540;
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,0);
    }

    private void object(BearRacerMesh mesh,float x,float y,float z,float rotation,
            float sx,float sy,float sz) {
        Matrix.setIdentityM(model,0);
        Matrix.translateM(model,0,x,y,z);
        Matrix.rotateM(model,0,rotation,0,1,0);
        Matrix.scaleM(model,0,sx,sy,sz);
        GLES20.glUniformMatrix4fv(modelUniform,1,false,model,0);
        mesh.draw(position,normal,color);
    }

    private void createObjects() {
        for(int type=0;type<4;type++) {
            BearRacerMesh.Builder b=new BearRacerMesh.Builder();
            float half=BearRacerBoard.obstacleHalfWidth(type);
            if(type==0) {
                b.cone(0,0,0,half,1.35f,0xff8b8b80,7);
                b.cone(.23f,0,0,half*.65f,1.6f,0xffa3a192,6);
            } else if(type==1) {
                b.box(0,0,0,half*2,.12f,1.25f,0xff343c43);
                b.cone(0,.1f,0,half*.9f,1.6f,0xfff0873d,12);
                b.cone(0,.72f,0,half*.53f,.55f,0xfff8e5be,12);
            } else if(type==2) {
                b.box(-.77f,0,0,.15f,1.4f,1.25f,0xff6b7474);
                b.box(.77f,0,0,.15f,1.4f,1.25f,0xff6b7474);
                b.box(0,.55f,0,half*2,.72f,.38f,0xffedb955);
                for(int i=0;i<4;i++) b.box(-.78f+i*.5f,.60f,-.20f,.20f,.62f,.025f,0xff42494b);
            } else {
                b.box(0,0,0,half*2,1.25f,1.3f,0xffb68b55);
                b.box(0,.57f,-.66f,half*2,.10f,.03f,0xffe2bb7a);
                b.box(0,0,-.67f,.10f,1.25f,.03f,0xffdfb071);
            }
            obstacles[type]=b.upload();
        }
        BearRacerMesh.Builder b=new BearRacerMesh.Builder();
        b.box(0,0,0,.72f,.78f,.72f,0xffeaaa34);
        b.box(0,.74f,0,.78f,.13f,.78f,0xfff5cd6b);
        b.box(0,.18f,-.365f,.47f,.35f,.01f,0xffffedbb);
        honey=b.upload();
        b=new BearRacerMesh.Builder();
        for(int i=0;i<20;i++) {
            double a=i*Math.PI/10, next=(i+1)*Math.PI/10;
            b.triangle(0,0,0,(float)Math.cos(a),0,(float)Math.sin(a),
                    (float)Math.cos(next),0,(float)Math.sin(next),0xff303c3e,.05f);
        }
        shadow=b.upload();
    }

    private static float tangent(int level,float z) {
        return (float)Math.toDegrees(Math.atan2(
                BearRacerCourse.center(level,z+1)-BearRacerCourse.center(level,z-1),2));
    }

    private static float channel(int color,int shift) { return ((color>>shift)&255)/255f; }
    private static float damp(float value,float target,float rate,float dt) {
        return value+(target-value)*(1-(float)Math.exp(-rate*dt));
    }
    private static void checkGl() {
        int error=GLES20.glGetError();
        if(error!=GLES20.GL_NO_ERROR) throw new IllegalStateException("GL error "+error);
    }
    void fail(Throwable error) {
        failed=true;
        ready=false;
        Log.e(TAG,"Realtime renderer failed; restoring Canvas renderer",error);
    }

    private static final class Frame {
        static final int CAPACITY=256;
        int level,phase,obstacleCount,pickupCount;
        float distance,x,speed,steer,time,crash;
        boolean boost,brake;
        final float[] obstacleZ=new float[CAPACITY], obstacleLane=new float[CAPACITY];
        final int[] obstacleType=new int[CAPACITY];
        final boolean[] obstacleGone=new boolean[CAPACITY];
        final float[] pickupZ=new float[CAPACITY], pickupLane=new float[CAPACITY];
        final boolean[] pickupGone=new boolean[CAPACITY];

        void copy(Frame other) {
            level=other.level; phase=other.phase; distance=other.distance; x=other.x;
            speed=other.speed; steer=other.steer; time=other.time; crash=other.crash;
            boost=other.boost; brake=other.brake;
            obstacleCount=other.obstacleCount; pickupCount=other.pickupCount;
            System.arraycopy(other.obstacleZ,0,obstacleZ,0,obstacleCount);
            System.arraycopy(other.obstacleLane,0,obstacleLane,0,obstacleCount);
            System.arraycopy(other.obstacleType,0,obstacleType,0,obstacleCount);
            System.arraycopy(other.obstacleGone,0,obstacleGone,0,obstacleCount);
            System.arraycopy(other.pickupZ,0,pickupZ,0,pickupCount);
            System.arraycopy(other.pickupLane,0,pickupLane,0,pickupCount);
            System.arraycopy(other.pickupGone,0,pickupGone,0,pickupCount);
        }
    }
}
