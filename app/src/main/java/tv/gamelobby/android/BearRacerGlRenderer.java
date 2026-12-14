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
    // Scale eye vectors before the varying boundary: mediump length must not
    // square hundreds of metres, or underflow at the near plane.
    private static final String VERTEX =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n" +
            "#else\nprecision mediump float;\n#endif\n" +
            "uniform highp mat4 uVP,uModel,uLightVP; uniform mat3 uNormal;" +
            "uniform highp vec3 uEye,uOrigin; uniform float uLocalDetail;" +
            "attribute highp vec3 aPosition; attribute vec3 aNormal;" +
            "attribute vec4 aColor,aSurface; varying vec4 vColor,vSurface,vShadow;" +
            "varying vec3 vNormal,vToEye,vDetail;" +
            "void main(){highp vec4 world=uModel*vec4(aPosition,1.0);" +
            "vNormal=normalize(uNormal*aNormal);vColor=aColor;vSurface=aSurface;" +
            "vToEye=(uEye-world.xyz)*0.0625;" +
            "vDetail=mix(world.xyz-uOrigin,aPosition,uLocalDetail)*aSurface.w;" +
            "vShadow=uLightVP*world;gl_Position=uVP*world;}";
    private static final String FRAGMENT =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n" +
            "#else\nprecision mediump float;\n#endif\n" +
            "varying vec4 vColor,vSurface,vShadow;varying vec3 vNormal,vToEye,vDetail;" +
            "uniform sampler2D uDetail,uMicroNormal,uShadow;uniform vec3 uFog,uSky;" +
            "uniform vec3 uFogLinear,uSkyLinear;" +
            "uniform float uAmbient,uSun,uShadowEnabled,uShadowTexel,uTime;" +
            "float tap(vec2 uv,float depth){vec2 rg=texture2D(uShadow,uv).rg;" +
            "return step(depth,rg.x+rg.y/255.0);}" +
            "float visibility(float slope){if(uShadowEnabled<0.001)return 1.0;" +
            "vec3 p=vShadow.xyz/vShadow.w*0.5+0.5;" +
            "if(p.x<=0.0||p.x>=1.0||p.y<=0.0||p.y>=1.0||p.z<=0.0||p.z>=1.0)return 1.0;" +
            "float edge=1.0-smoothstep(0.76,0.98,max(abs(p.x*2.0-1.0),abs(p.y*2.0-1.0)));" +
            "float d=p.z-max(0.00045,0.0012*(1.0-slope));" +
            "vec2 a=vec2(0.37,0.93)*uShadowTexel,b=vec2(-0.93,0.37)*uShadowTexel;" +
            "float s=tap(p.xy,d)+tap(p.xy+a,d)+tap(p.xy-a,d)+tap(p.xy+b,d)+tap(p.xy-b,d);" +
            "return mix(1.0,s*0.2,edge*0.86*uShadowEnabled);}" +
            "void main(){float dist=length(vToEye)*16.0;float fog=smoothstep(100.0,340.0,dist);" +
            "if(vSurface.x>8.5){float alpha=(1.0-smoothstep(0.15,1.0,length(vDetail.xz)))*0.38;" +
            "gl_FragColor=vec4(mix(vec3(0.055,0.075,0.08),uFog,fog),alpha*(1.0-fog));return;}" +
            "vec3 n=normalize(vNormal),an=abs(n);vec2 uv=vDetail.xz;" +
            "vec3 tu=vec3(1.0,0.0,0.0),tv=vec3(0.0,0.0,1.0);" +
            "if(an.y<max(an.x,an.z)){if(an.x>an.z){uv=vDetail.zy;tu=vec3(0.0,0.0,1.0);}" +
            "else{uv=vDetail.xy;}tv=vec3(0.0,1.0,0.0);}" +
            "float kind=vSurface.x;bool water=kind>3.5&&kind<4.5;" +
            "if(water)uv+=vec2(uTime*0.005,uTime*0.003);" +
            "vec4 grain=texture2D(uDetail,uv);" +
            "vec4 microData=texture2D(uMicroNormal,uv);" +
            "float detail=grain.r;float amount=0.035;" +
            "if(kind>0.5&&kind<1.5){amount=0.32;}" +
            "else if(kind>1.5&&kind<2.5){detail=grain.g;amount=0.32;}" +
            "else if(kind>2.5&&kind<3.5){detail=grain.b;amount=0.36;}" +
            "else if(water){detail=grain.g;amount=0.10;}" +
            "else if(kind>4.5&&kind<5.5){detail=grain.a;amount=0.22;}" +
            "else if(kind>5.5&&kind<6.5){amount=0.14;}" +
            "else if(kind>7.5){detail=grain.g;amount=0.38;}" +
            "float micro=(1.0-smoothstep(12.0,95.0,dist))*amount;" +
            "tu=normalize(tu-n*dot(tu,n));tv=normalize(tv-n*dot(tv,n));" +
            "n=normalize(n+(tu*(microData.r*2.0-1.0)+tv*(microData.g*2.0-1.0))*micro);" +
            "vec3 base=pow(vColor.rgb,vec3(2.2))*(1.0+(detail-0.5)*amount);" +
            "float rough=clamp(vSurface.y+(microData.a-0.5)*0.08,0.12,1.0),metal=clamp(vSurface.z,0.0,1.0);" +
            "vec3 v=normalize(vToEye),l=normalize(vec3(-0.45,0.85,-0.35));" +
            "float nl=max(dot(n,l),0.0),nv=max(dot(n,v),0.0);" +
            "vec3 h=normalize(l+v),f0=mix(vec3(0.04),base,metal);" +
            "vec3 fresnel=f0+(1.0-f0)*pow(1.0-nv,5.0);" +
            "float gloss=pow(max(dot(n,h),0.0),mix(180.0,6.0,rough*rough));" +
            "float shadow=visibility(nl);" +
            "vec3 ambient=mix(vec3(0.12,0.15,0.18),vec3(0.38,0.45,0.51),n.y*0.5+0.5);" +
            "vec3 lit=base*(ambient*uAmbient*microData.b+vec3(1.0,0.91,0.76)*nl*uSun*shadow)*(1.0-metal*0.65);" +
            "lit+=f0*gloss*(1.4-rough)*uSun*shadow*2.2;" +
            "vec3 reflected=reflect(-v,n);" +
            "vec3 environment=mix(uFogLinear*0.32,uSkyLinear," +
            "smoothstep(-0.15,0.8,reflected.y));" +
            "lit+=environment*fresnel*(1.0-rough)*uAmbient;" +
            "if(water)lit+=vec3(0.12,0.16,0.17)*pow(1.0-nv,3.0);" +
            "lit=mix(lit,base*1.8,vColor.a);" +
            "vec3 mapped=pow(max(lit,vec3(0.0))/(max(lit,vec3(0.0))+0.42),vec3(1.0/2.2));" +
            "gl_FragColor=vec4(mix(mapped,uFog,fog),1.0);}";
    private static final String SHADOW_VERTEX =
            "uniform mat4 uLightVP,uModel;attribute vec3 aPosition;" +
            "void main(){gl_Position=uLightVP*uModel*vec4(aPosition,1.0);}";
    private static final String SHADOW_FRAGMENT =
            "precision highp float;" +
            "void main(){vec2 rg=fract(gl_FragCoord.z*vec2(1.0,255.0));" +
            "rg.x-=rg.y/255.0;gl_FragColor=vec4(rg,0.0,1.0);}";
    private static final String SKY_VERTEX =
            "attribute vec3 aPosition; varying vec2 vUV;" +
            "void main(){vUV=aPosition.xy*0.5+0.5;gl_Position=vec4(aPosition.xy,1.0,1.0);}";
    private static final String SKY_FRAGMENT =
            "precision mediump float; varying vec2 vUV; uniform vec3 uSky,uFog;" +
            "uniform sampler2D uDetail;uniform float uNight,uDark,uTime; void main(){" +
            "vec3 c=mix(uFog,uSky,smoothstep(0.30,1.0,vUV.y));" +
            "float cloud=texture2D(uDetail,vec2(vUV.x*0.45+uTime*0.0005,vUV.y*0.32),4.0).g;" +
            "float veil=smoothstep(0.46,0.64,cloud)*smoothstep(0.47,0.67,vUV.y);" +
            "c=mix(c,vec3(0.96,0.94,0.88),veil*0.34*(1.0-uNight));" +
            "float d=length((vUV-vec2(0.22,0.78))*vec2(1.78,1.0));" +
            "vec3 sun=mix(vec3(1.0,0.89,0.65),vec3(0.82,0.88,1.0),uNight);" +
            "c=mix(c,sun,exp(-d*12.0)*0.24+(1.0-smoothstep(0.019,0.025,d))*0.7);" +
            "gl_FragColor=vec4(c*(1.0-uDark*0.72),1.0);}";

    private final Context context;
    private final Frame pending = new Frame();
    private final Frame frame = new Frame();
    private final float[] projection = new float[16], view = new float[16];
    private final float[] vp = new float[16], model = new float[16];
    private final float[] carModel = new float[16];
    private final float[] lightView = new float[16], lightProjection = new float[16];
    private final float[] lightVp = new float[16], inverseModel = new float[16];
    private final float[] normalMatrix = new float[9];
    private final float[] projected = new float[4], anchor = new float[4];
    private BearRacerMesh[] chunks;
    private BearRacerMesh racer, wheel, honey, shadow, skyMesh;
    private final BearRacerMesh[] obstacles = new BearRacerMesh[4];
    private int courseLevel = -1;
    private int program, position, normal, color, surface, vpUniform, modelUniform;
    private int eyeUniform, fogUniform, ambientUniform;
    private int normalUniform, lightUniform, originUniform, localUniform, sunUniform;
    private int textureUniform, shadowUniform, shadowEnabledUniform, shadowTexelUniform;
    private int materialSkyUniform, timeUniform, detailTexture, normalTexture;
    private int microNormalUniform, fogLinearUniform, skyLinearUniform;
    private int shadowProgram, shadowPosition, shadowVpUniform, shadowModelUniform;
    private BearRacerMaterials.Shadow shadowTarget;
    private boolean depthPass;
    private int skyProgram, skyPosition, skyColorUniform, skyFogUniform;
    private int skyNightUniform, skyDarkUniform, skyDetailUniform, skyTimeUniform;
    private int width, height;
    private float cameraX, cameraY, cameraDistance, fov = 56, tunnelLight, bodyPitch;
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
        racer = null;
        wheel = null;
        shadowTarget = null;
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
            surface = GLES20.glGetAttribLocation(program, "aSurface");
            vpUniform = GLES20.glGetUniformLocation(program, "uVP");
            modelUniform = GLES20.glGetUniformLocation(program, "uModel");
            eyeUniform = GLES20.glGetUniformLocation(program, "uEye");
            fogUniform = GLES20.glGetUniformLocation(program, "uFog");
            ambientUniform = GLES20.glGetUniformLocation(program, "uAmbient");
            normalUniform = GLES20.glGetUniformLocation(program, "uNormal");
            lightUniform = GLES20.glGetUniformLocation(program, "uLightVP");
            originUniform = GLES20.glGetUniformLocation(program, "uOrigin");
            localUniform = GLES20.glGetUniformLocation(program, "uLocalDetail");
            sunUniform = GLES20.glGetUniformLocation(program, "uSun");
            textureUniform = GLES20.glGetUniformLocation(program, "uDetail");
            shadowUniform = GLES20.glGetUniformLocation(program, "uShadow");
            shadowEnabledUniform = GLES20.glGetUniformLocation(program, "uShadowEnabled");
            shadowTexelUniform = GLES20.glGetUniformLocation(program, "uShadowTexel");
            materialSkyUniform = GLES20.glGetUniformLocation(program, "uSky");
            timeUniform = GLES20.glGetUniformLocation(program, "uTime");
            microNormalUniform = GLES20.glGetUniformLocation(program, "uMicroNormal");
            fogLinearUniform = GLES20.glGetUniformLocation(program, "uFogLinear");
            skyLinearUniform = GLES20.glGetUniformLocation(program, "uSkyLinear");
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
            skyDetailUniform = GLES20.glGetUniformLocation(skyProgram,"uDetail");
            skyTimeUniform = GLES20.glGetUniformLocation(skyProgram,"uTime");
            detailTexture = BearRacerMaterials.loadDetail(context, false);
            normalTexture = BearRacerMaterials.loadDetail(context, true);
            checkGl();
            shadowTarget = BearRacerMaterials.Shadow.create();
            try { if (shadowTarget != null) {
                shadowProgram = GLES20.glCreateProgram();
                GLES20.glAttachShader(shadowProgram, shader(GLES20.GL_VERTEX_SHADER, SHADOW_VERTEX));
                GLES20.glAttachShader(shadowProgram, shader(GLES20.GL_FRAGMENT_SHADER, SHADOW_FRAGMENT));
                GLES20.glLinkProgram(shadowProgram);
                GLES20.glGetProgramiv(shadowProgram, GLES20.GL_LINK_STATUS, status, 0);
                if (status[0] == 0) throw new IllegalStateException(
                        GLES20.glGetProgramInfoLog(shadowProgram));
                shadowPosition = GLES20.glGetAttribLocation(shadowProgram, "aPosition");
                shadowVpUniform = GLES20.glGetUniformLocation(shadowProgram, "uLightVP");
                shadowModelUniform = GLES20.glGetUniformLocation(shadowProgram, "uModel");
                checkGl();
            } } catch (RuntimeException e) {
                shadowTarget.release();
                shadowTarget = null;
                GLES20.glDeleteProgram(shadowProgram);
                for (int i=0;i<16 && GLES20.glGetError()!=GLES20.GL_NO_ERROR;i++) { }
                Log.w(TAG,"Optional shadow program unavailable; using contact shadows",e);
            }
            BearRacerMesh.Builder sky = new BearRacerMesh.Builder();
            sky.quad(-1,-1,0,1,-1,0,1,1,0,-1,1,0,0xffffff,1);
            skyMesh = sky.upload();
            try {
                racer = loadModel("racer-body");
                wheel = loadModel("racer-wheel");
                checkGl();
            } catch (Exception e) {
                if (racer != null) racer.release();
                if (wheel != null) wheel.release();
                wheel = null;
                for (int i=0;i<16 && GLES20.glGetError()!=GLES20.GL_NO_ERROR;i++) { }
                racer = loadModel("racer");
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

    private BearRacerMesh loadModel(String name) throws java.io.IOException {
        try (InputStream input=context.getAssets().open("bear-racer/"+name+".brm")) {
            return BearRacerMesh.load(input);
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
        bodyPitch = damp(bodyPitch,frame.brake ? 1.8f : frame.boost ? -1.2f : 0,6,dt);
        float tunnel = BearRacerBoard.zoneAt(frame.level, distance)
                == BearRacerBoard.Zone.TUNNEL ? 1 : 0;
        tunnelLight = damp(tunnelLight,tunnel,2.4f,dt);
        updateLight(distance);
        if (shadowTarget != null) {
            GLES20.glDisable(GLES20.GL_DITHER); // Preserve packed depth bytes.
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, shadowTarget.framebuffer);
            GLES20.glViewport(0,0,shadowTarget.size,shadowTarget.size);
            GLES20.glClearColor(1,1,1,1);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
            GLES20.glUseProgram(shadowProgram);
            GLES20.glUniformMatrix4fv(shadowVpUniform,1,false,lightVp,0);
            drawScene(true,distance,carX,carY,carZ);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
            GLES20.glEnable(GLES20.GL_DITHER);
        }
        GLES20.glViewport(0,0,width,height);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,detailTexture);
        int sky = BearRacerCourse.SKY[frame.level], fog = BearRacerCourse.FOG[frame.level];
        GLES20.glClearColor(channel(sky,16)*(1-.75f*tunnelLight),
                channel(sky,8)*(1-.75f*tunnelLight),
                channel(sky,0)*(1-.72f*tunnelLight),1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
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
        GLES20.glUniformMatrix4fv(vpUniform,1,false,vp,0);
        GLES20.glUniformMatrix4fv(lightUniform,1,false,lightVp,0);
        GLES20.glUniform3f(eyeUniform,cameraX,cameraY,distance-9);
        // 32 m rebasing keeps fragment coordinates small. Detail scales are
        // powers of two, so moving the origin never changes the texture phase.
        GLES20.glUniform3f(originUniform,(float)Math.floor(cameraX/32)*32,0,
                (float)Math.floor(distance/32)*32);
        GLES20.glUniform3f(fogUniform,channel(fog,16)*(1-.60f*tunnelLight),
                channel(fog,8)*(1-.60f*tunnelLight),channel(fog,0)*(1-.58f*tunnelLight));
        GLES20.glUniform3f(materialSkyUniform,channel(sky,16),channel(sky,8),channel(sky,0));
        GLES20.glUniform3f(fogLinearUniform,
                linear(channel(fog,16)*(1-.60f*tunnelLight)),
                linear(channel(fog,8)*(1-.60f*tunnelLight)),
                linear(channel(fog,0)*(1-.58f*tunnelLight)));
        GLES20.glUniform3f(skyLinearUniform,
                linear(channel(sky,16)),linear(channel(sky,8)),linear(channel(sky,0)));
        GLES20.glUniform1f(ambientUniform,(frame.level==3?.68f:1f)-.35f*tunnelLight);
        GLES20.glUniform1f(sunUniform,(frame.level==3?.38f:1.05f)*(1-.94f*tunnelLight));
        GLES20.glUniform1f(timeUniform,frame.time);
        GLES20.glUniform1i(textureUniform,0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,
                shadowTarget == null ? detailTexture : shadowTarget.texture);
        GLES20.glUniform1i(shadowUniform,1);
        GLES20.glUniform1f(shadowEnabledUniform,shadowTarget == null ? 0 : 1-tunnelLight);
        GLES20.glUniform1f(shadowTexelUniform,shadowTarget == null ? 0 : 1f/shadowTarget.size);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,normalTexture);
        GLES20.glUniform1i(microNormalUniform,2);
        drawScene(false,distance,carX,carY,carZ);
        drawSky(sky,fog);
        anchor[0]=carX; anchor[1]=carY; anchor[2]=carZ; anchor[3]=1;
        Matrix.multiplyMV(projected,0,vp,0,anchor,0);
        if(projected[3]>.01f) {
            playerScreenX=(projected[0]/projected[3]+1)*960;
            playerScreenY=(1-projected[1]/projected[3])*540;
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
    }

    private void drawSky(int sky,int fog) {
        GLES20.glDepthFunc(GLES20.GL_LEQUAL);
        GLES20.glDepthMask(false);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,detailTexture);
        GLES20.glUseProgram(skyProgram);
        GLES20.glUniform3f(skyColorUniform,channel(sky,16),channel(sky,8),channel(sky,0));
        GLES20.glUniform3f(skyFogUniform,channel(fog,16),channel(fog,8),channel(fog,0));
        GLES20.glUniform1f(skyNightUniform,frame.level==3?1:0);
        GLES20.glUniform1f(skyDarkUniform,tunnelLight);
        GLES20.glUniform1i(skyDetailUniform,0);
        GLES20.glUniform1f(skyTimeUniform,frame.time);
        GLES20.glEnableVertexAttribArray(skyPosition);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,skyMesh.bufferId());
        GLES20.glVertexAttribPointer(skyPosition,3,GLES20.GL_FLOAT,false,BearRacerMesh.STRIDE,0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,6);
        GLES20.glDisableVertexAttribArray(skyPosition);
        GLES20.glDepthMask(true);
        GLES20.glDepthFunc(GLES20.GL_LESS);
    }

    private void updateLight(float distance) {
        float z=distance+18, x=BearRacerCourse.center(frame.level,z);
        Matrix.setLookAtM(lightView,0,x-45,86,z-35,x,1,z,0,1,0);
        Matrix.orthoM(lightProjection,0,-24,24,-24,24,10,210);
        Matrix.multiplyMM(lightVp,0,lightProjection,0,lightView,0);
        // Quantize the light-space origin to texels to reduce shadow crawling.
        if(shadowTarget!=null) {
            float step=2f/shadowTarget.size;
            lightVp[12]=Math.round(lightVp[12]/step)*step;
            lightVp[13]=Math.round(lightVp[13]/step)*step;
        }
    }

    private void drawScene(boolean depth,float distance,float carX,float carY,float carZ) {
        depthPass=depth;
        GLES20.glEnableVertexAttribArray(depth ? shadowPosition : position);
        if(!depth) {
            GLES20.glEnableVertexAttribArray(normal);
            GLES20.glEnableVertexAttribArray(color);
            GLES20.glEnableVertexAttribArray(surface);
            GLES20.glUniform1f(localUniform,0);
        }
        Matrix.setIdentityM(model,0);
        setModel();
        int first = Math.max(0,(int)(distance-30)/BearRacerCourse.CHUNK);
        int last = Math.min(chunks.length-1,(int)(distance+(depth?125:330))/BearRacerCourse.CHUNK);
        for(int i=first;i<=last;i++) drawMesh(chunks[i]);
        if(!depth) GLES20.glUniform1f(localUniform,1);
        for(int i=0;i<frame.obstacleCount;i++) {
            float z=frame.obstacleZ[i];
            if(frame.obstacleGone[i] || z<distance-4 || z>distance+(depth?125:290)) continue;
            float x=BearRacerCourse.center(frame.level,z)+frame.obstacleLane[i]*6;
            if(!depth) contact(x,BearRacerCourse.height(z),z,1.2f,1.1f);
            object(obstacles[frame.obstacleType[i]],x,BearRacerCourse.height(z),z,
                    tangent(frame.level,z),1,1,1);
        }
        for(int i=0;i<frame.pickupCount;i++) {
            float z=frame.pickupZ[i];
            if(frame.pickupGone[i] || z<distance-4 || z>distance+(depth?125:250)) continue;
            float x=BearRacerCourse.center(frame.level,z)+frame.pickupLane[i]*6;
            if(!depth) contact(x,BearRacerCourse.height(z),z,.6f,.6f);
            object(honey,x,BearRacerCourse.height(z)+.65f
                    +(float)Math.sin(frame.time*3+i)*.10f,z,frame.time*35,1,1,1);
        }
        if(!depth) contact(carX,carY,carZ,1.02f,1.8f);
        Matrix.setIdentityM(model,0);
        Matrix.translateM(model,0,carX,carY,carZ);
        Matrix.rotateM(model,0,tangent(frame.level,carZ)+frame.steer*5.5f,0,1,0);
        Matrix.rotateM(model,0,Math.max(-4.2f,Math.min(4.2f,-frame.steer*2.2f)),0,0,1);
        Matrix.rotateM(model,0,bodyPitch,1,0,0);
        if(frame.crash>0) Matrix.rotateM(model,0,
                (float)Math.sin(frame.crash*7)*frame.crash*12,0,1,0);
        setModel();
        drawMesh(racer);
        if(wheel!=null) {
            System.arraycopy(model,0,carModel,0,16);
            float roll=(float)((frame.distance/.40f*180/Math.PI)%360);
            float steer=Math.max(-18,Math.min(18,frame.steer*9));
            for(int side=-1;side<=1;side+=2) for(int axle=0;axle<2;axle++) {
                System.arraycopy(carModel,0,model,0,16);
                Matrix.translateM(model,0,side*.76f,.43f,axle==0?.96f:-1f);
                if(axle==0) Matrix.rotateM(model,0,steer,0,1,0);
                Matrix.rotateM(model,0,roll,1,0,0);
                Matrix.scaleM(model,0,side,1,1);
                setModel();
                drawMesh(wheel);
            }
        }
        GLES20.glDisableVertexAttribArray(depth ? shadowPosition : position);
        if(!depth) {
            GLES20.glDisableVertexAttribArray(normal);
            GLES20.glDisableVertexAttribArray(color);
            GLES20.glDisableVertexAttribArray(surface);
        }
    }

    private void contact(float x,float y,float z,float sx,float sz) {
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA,GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glDepthMask(false);
        object(shadow,x,y+.024f,z,0,sx,1,sz);
        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_BLEND);
    }

    private void setModel() {
        GLES20.glUniformMatrix4fv(depthPass?shadowModelUniform:modelUniform,1,false,model,0);
        if(!depthPass) {
            Matrix.invertM(inverseModel,0,model,0);
            for(int c=0;c<3;c++) for(int r=0;r<3;r++) {
                normalMatrix[c*3+r]=inverseModel[r*4+c];
            }
            GLES20.glUniformMatrix3fv(normalUniform,1,false,normalMatrix,0);
        }
    }

    private void drawMesh(BearRacerMesh mesh) {
        if(depthPass) mesh.drawDepth(shadowPosition);
        else mesh.draw(position,normal,color,surface);
    }

    private void object(BearRacerMesh mesh,float x,float y,float z,float rotation,
            float sx,float sy,float sz) {
        Matrix.setIdentityM(model,0);
        Matrix.translateM(model,0,x,y,z);
        Matrix.rotateM(model,0,rotation,0,1,0);
        Matrix.scaleM(model,0,sx,sy,sz);
        setModel();
        drawMesh(mesh);
    }

    private void createObjects() {
        for(int type=0;type<4;type++) {
            BearRacerMesh.Builder b=new BearRacerMesh.Builder();
            b.surface(type==0?BearRacerMesh.STONE:type==3?BearRacerMesh.WOOD:
                    BearRacerMesh.PAINT,type==0?.94f:type==3?.83f:.48f,0,type==3?1:2);
            float half=BearRacerBoard.obstacleHalfWidth(type);
            if(type==0) {
                b.ellipsoid(-half*.35f,.47f,0,half*.65f,.55f,.59f,0xff8b8b80,9,6);
                b.ellipsoid(half*.40f,.39f,.05f,half*.60f,.46f,.55f,0xffa3a192,8,5);
                b.ellipsoid(0,.89f,-.04f,half*.55f,.63f,.49f,0xff9b9a8d,9,6);
            } else if(type==1) {
                b.surface(BearRacerMesh.RUBBER,.96f,0,4);
                b.box(0,0,0,half*2,.12f,1.25f,0xff343c43);
                b.surface(BearRacerMesh.PAINT,.40f,0,2);
                b.cone(0,.1f,0,half*.9f,1.6f,0xfff0873d,12);
                for(float base:new float[]{.56f,1.02f}) {
                    float r=half*.9f*(1-(base-.1f)/1.6f);
                    float t=half*.9f*(1-(base+.18f-.1f)/1.6f);
                    b.frustum(0,base,0,r+.006f,t+.006f,.18f,0xfff8e5be,12);
                }
            } else if(type==2) {
                b.box(-.77f,0,0,.15f,1.4f,1.25f,0xff6b7474);
                b.box(.77f,0,0,.15f,1.4f,1.25f,0xff6b7474);
                b.box(0,.55f,0,half*2,.72f,.38f,0xffedb955);
                for(int i=0;i<4;i++) b.box(-.78f+i*.5f,.60f,-.20f,.20f,.62f,.025f,0xff42494b);
                for(int side:new int[]{-1,1}) {
                    b.box(side*.77f,0,-.37f,.25f,.11f,.55f,0xff434e51);
                    b.box(side*.77f,0,.37f,.25f,.11f,.55f,0xff434e51);
                    b.ellipsoid(side*.77f,1.4f,0,.12f,.12f,.12f,0xffffd078,10,6);
                }
            } else {
                b.box(0,0,0,half*2,1.25f,1.3f,0xffb68b55);
                b.box(0,.57f,-.66f,half*2,.10f,.03f,0xffe2bb7a);
                b.box(0,0,-.67f,.10f,1.25f,.03f,0xffdfb071);
                for(int side:new int[]{-1,1}) {
                    b.box(side*(half-.06f),0,-.62f,.12f,1.25f,.06f,0xffdfb071);
                }
                b.beam(-half+.1f,.08f,-.64f,half-.1f,1.14f,-.64f,.04f,0xffdfb071);
            }
            obstacles[type]=b.upload();
        }
        BearRacerMesh.Builder b=new BearRacerMesh.Builder();
        b.surface(BearRacerMesh.PAINT,.30f,.10f,2);
        b.frustum(0,0,0,.31f,.38f,.17f,0xffd99428,16);
        b.frustum(0,.17f,0,.38f,.34f,.52f,0xffeaaa34,16);
        b.frustum(0,.69f,0,.34f,.30f,.08f,0xfff4c254,16);
        b.surface(BearRacerMesh.WOOD,.64f,0,2);
        b.frustum(0,.77f,0,.38f,.38f,.10f,0xffe4ba68,16);
        b.surface(BearRacerMesh.PAINT,.28f,0,2);
        b.box(0,.22f,-.371f,.36f,.30f,.014f,0xffffedbb);
        for(int side:new int[]{-1,1}) b.ellipsoid(side*.18f,.58f,-.30f,
                .055f,.14f,.055f,0xfff7bf3c,10,6);
        honey=b.upload();
        b=new BearRacerMesh.Builder();
        b.surface(BearRacerMesh.CONTACT,1,0,1);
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
    private static float linear(float value) { return (float)Math.pow(value,2.2); }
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
