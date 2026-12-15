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

    // Pre-normalized world sun/moon vectors (+Z forward, +Y up, +X right).
    private static final float[][] SUN_DIR = {
            normalizeVec(-0.68f, 0.48f, 0.55f),  // Desert sunset (warm side-backlight)
            normalizeVec(-0.78f, 0.58f, 0.22f),  // Coast morning (side-front clarity)
            normalizeVec(-0.76f, 0.60f, 0.22f),  // Huajiang canyon (side-front clarity)
            normalizeVec(-0.60f, 0.45f, -0.35f), // Shanghai Bund night (moon from side-rear)
    };
    private static final float[][] SUN_COLOR = {
            {1.18f, 0.84f, 0.54f},
            {1.06f, 0.99f, 0.88f},
            {1.04f, 0.96f, 0.85f},
            {0.58f, 0.72f, 0.98f},
    };
    private static final float[][] GROUND_BOUNCE = {
            {0.34f, 0.20f, 0.10f},
            {0.22f, 0.30f, 0.28f},
            {0.16f, 0.24f, 0.18f},
            {0.04f, 0.06f, 0.12f},
    };
    private static final float[][] RIM_COLOR = {
            {0.54f, 0.34f, 0.16f},
            {0.34f, 0.48f, 0.52f},
            {0.30f, 0.42f, 0.38f},
            {0.30f, 0.42f, 0.68f},
    };
    private static final float[][] LIFT = {
            {0.004f, 0.002f, 0.006f},
            {0.002f, 0.005f, 0.008f},
            {0.003f, 0.005f, 0.007f},
            {0.004f, 0.006f, 0.014f},
    };
    private static final float[][] GAIN = {
            {1.04f, 1.00f, 0.96f},
            {1.00f, 1.02f, 1.01f},
            {1.00f, 1.01f, 1.00f},
            {0.97f, 0.99f, 1.04f},
    };
    private static final float[] EXPOSURE = {1.50f, 1.44f, 1.44f, 1.32f};
    private static final float[] SATURATION = {1.12f, 1.12f, 1.08f, 1.12f};
    private static final float[] AMBIENT_BASE = {0.34f, 0.38f, 0.34f, 0.22f};
    private static final float[] SUN_BASE = {1.62f, 1.56f, 1.54f, 0.52f};
    private static final float[] HEIGHT_FOG = {0.0f, 0.0f, 0.52f, 0.0f};

    // Scale eye vectors before the varying boundary: mediump length must not
    // square hundreds of metres, or underflow at the near plane.
    private static final String VERTEX =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n" +
            "#else\nprecision mediump float;\n#endif\n" +
            "uniform highp mat4 uVP,uModel,uLightVP; uniform mat3 uNormal;" +
            "uniform highp vec3 uEye,uOrigin,uCarPos; uniform float uLocalDetail;" +
            "attribute highp vec3 aPosition; attribute vec3 aNormal;" +
            "attribute vec4 aColor,aSurface; varying vec4 vColor,vSurface,vShadow;" +
            "varying vec3 vNormal,vToEye,vDetail,vWorldRel,vCarRel;" +
            "void main(){highp vec4 world=uModel*vec4(aPosition,1.0);" +
            "vNormal=normalize(uNormal*aNormal);vColor=aColor;vSurface=aSurface;" +
            "vToEye=(uEye-world.xyz)*0.0625;" +
            "vWorldRel=world.xyz-uOrigin;" +
            "vCarRel=world.xyz-uCarPos;" +
            "vDetail=mix(vWorldRel,aPosition,uLocalDetail)*aSurface.w;" +
            "vShadow=uLightVP*world;gl_Position=uVP*world;}";
    private static final String FRAGMENT =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n" +
            "#else\nprecision mediump float;\n#endif\n" +
            "varying vec4 vColor,vSurface,vShadow;varying vec3 vNormal,vToEye,vDetail,vWorldRel,vCarRel;" +
            "uniform sampler2D uDetail,uMicroNormal,uShadow;" +
            "uniform vec3 uFogLinear,uSkyLinear,uHorizonLinear,uSunDir,uSunColor,uGroundBounce,uRimColor,uLift,uGain;" +
            "uniform vec2 uCarFwd;" +
            "uniform float uAmbient,uSun,uShadowEnabled,uShadowTexel,uTime,uExposure,uSaturation;" +
            "uniform float uTunnel,uNight,uHeadlight,uBrake,uHeightFog,uLocalDetail,uRimMask;" +
            "vec3 acesFit(vec3 x){return clamp((x*(2.51*x+0.03))/(x*(2.43*x+0.59)+0.14),0.0,1.0);}" +
            "vec3 grade(vec3 lit){vec3 c=acesFit(lit*uExposure);" +
            "float luma=dot(c,vec3(0.2126,0.7152,0.0722));" +
            "c=clamp(mix(vec3(luma),c,uSaturation),0.0,1.0);" +
            "c=clamp(uLift+c*(uGain-uLift),0.0,1.0);" +
            "return pow(c,vec3(1.0/2.2));}" +
            "float tap(vec2 uv,float depth){vec2 rg=texture2D(uShadow,uv).rg;" +
            "return step(depth,rg.x+rg.y/255.0);}" +
            "float visibility(float slope){if(uShadowEnabled<0.001)return 1.0;" +
            "vec3 p=vShadow.xyz/vShadow.w*0.5+0.5;" +
            "if(p.x<=0.0||p.x>=1.0||p.y<=0.0||p.y>=1.0||p.z<=0.0||p.z>=1.0)return 1.0;" +
            "float edge=1.0-smoothstep(0.72,0.97,max(abs(p.x*2.0-1.0),abs(p.y*2.0-1.0)));" +
            "float d=p.z-max(0.00045,0.00125*(1.0-slope));" +
            "float t=uShadowTexel*1.15;" +
            "float s=tap(p.xy+vec2(-0.326,-0.406)*t,d)+tap(p.xy+vec2(-0.840,-0.074)*t,d)+" +
            "tap(p.xy+vec2(-0.696,0.457)*t,d)+tap(p.xy+vec2(-0.203,0.621)*t,d)+" +
            "tap(p.xy+vec2(0.962,-0.195)*t,d)+tap(p.xy+vec2(0.473,-0.480)*t,d)+" +
            "tap(p.xy+vec2(0.519,0.767)*t,d)+tap(p.xy+vec2(0.185,-0.893)*t,d);" +
            "return mix(1.0,s*0.125,edge*0.88*uShadowEnabled);}" +
            "void main(){float dist=length(vToEye)*16.0;float fog=smoothstep(105.0,355.0,dist);" +
            "fog=clamp(max(fog,uHeightFog*exp(-max(0.0,vWorldRel.y+23.0)*0.13)*smoothstep(25.0,150.0,dist)),0.0,1.0);" +
            "if(vSurface.x>10.5){float radial=smoothstep(0.0,1.0,vColor.a);" +
            "float falloff=abs(vNormal.y)>0.5?radial*radial*0.42:pow(radial,4.0)*0.48;" +
            "gl_FragColor=vec4(pow(vColor.rgb,vec3(2.2))*falloff*(1.0-fog),1.0);return;}" +
            "if(vSurface.x>9.5){float fade=1.0-uShadowEnabled*0.82;" +
            "float alpha=(1.0-smoothstep(0.12,1.0,length(vDetail.xz)))*0.36*fade;" +
            "gl_FragColor=vec4(grade(mix(vec3(0.015,0.02,0.024),uFogLinear,fog)),alpha*(1.0-fog));return;}" +
            "vec3 n=normalize(vNormal),an=abs(n);vec2 uv=vDetail.xz;" +
            "vec3 tu=vec3(1.0,0.0,0.0),tv=vec3(0.0,0.0,1.0);" +
            "if(an.y<max(an.x,an.z)){if(an.x>an.z){uv=vDetail.zy;tu=vec3(0.0,0.0,1.0);}" +
            "else{uv=vDetail.xy;}tv=vec3(0.0,1.0,0.0);}" +
            "float kind=vSurface.x;bool water=kind>3.5&&kind<4.5;" +
            "vec4 grain=texture2D(uDetail,uv);" +
            "vec4 microData=water?0.5*(texture2D(uMicroNormal,uv*0.42+vec2(uTime*0.018,uTime*0.012))+" +
            "texture2D(uMicroNormal,uv*0.71+vec2(-uTime*0.014,uTime*0.021))):texture2D(uMicroNormal,uv);" +
            "float detail=grain.r;float amount=0.022;" +
            "if(kind>0.5&&kind<1.5){amount=0.20;}" +
            "else if(kind>1.5&&kind<2.5){detail=mix(grain.r,grain.g,0.5);amount=0.22;}" +
            "else if(kind>2.5&&kind<3.5){detail=grain.b;amount=0.28;}" +
            "else if(water){detail=grain.g;amount=0.08;}" +
            "else if(kind>4.5&&kind<5.5){detail=grain.a;amount=0.14;}" +
            "else if(kind>5.5&&kind<6.5){amount=0.14;}" +
            "else if(kind>6.5&&kind<7.5){detail=grain.b;amount=0.07;}" +
            "else if(kind>7.5&&kind<8.5){detail=grain.g;amount=0.14;}" +
            "else if(kind>8.5){detail=grain.a;amount=0.20;}" +
            "float micro=(water?(1.0-smoothstep(60.0,260.0,dist))*0.42:(1.0-smoothstep(14.0,105.0,dist))*amount);" +
            "tu=normalize(tu-n*dot(tu,n));tv=normalize(tv-n*dot(tv,n));" +
            "n=normalize(n+(tu*(microData.r*2.0-1.0)+tv*(microData.g*2.0-1.0))*micro);" +
            "vec3 base=pow(vColor.rgb,vec3(2.2))*(1.0+(detail-0.5)*amount);" +
            "if(kind>7.5&&kind<8.5&&uNight<0.5&&uHeightFog<0.1){" +
            "base*=1.0+0.055*sin(vWorldRel.z*0.62+vWorldRel.x*0.24+grain.g*4.0);}" +
            "float rough=clamp(vSurface.y+(microData.a-0.5)*0.05,0.08,1.0),metal=clamp(vSurface.z,0.0,1.0);" +
            "vec3 v=normalize(vToEye),l=uSunDir;" +
            "float nl=max(dot(n,l),0.0),nv=max(dot(n,v),0.0);" +
            "float nlGate=smoothstep(0.0,0.12,nl);" +
            "vec3 h=normalize(l+v),f0=mix(vec3(water?0.02:0.04),base,metal);" +
            "vec3 fresnel=f0+(1.0-f0)*pow(1.0-nv,5.0);" +
            "float expMain=mix(128.0,6.0,rough*rough);" +
            "float specMain=pow(max(dot(n,h),0.0),expMain)*((expMain+8.0)*0.0398)*nlGate;" +
            "float shadow=mix(visibility(nl),1.0,uTunnel);" +
            "vec3 ambient=mix(uGroundBounce,uSkyLinear*0.72,n.y*0.5+0.5)*uAmbient*microData.b;" +
            "vec3 lit=base*(ambient+uSunColor*nl*uSun*shadow)*(1.0-metal*0.72);" +
            "lit+=fresnel*specMain*uSunColor*uSun*shadow;" +
            "if(kind<0.5&&rough<0.24&&vColor.a<0.1){" +
            "float coat=pow(max(dot(n,h),0.0),150.0)*19.75*nlGate;" +
            "float cf=0.04+0.96*pow(1.0-nv,5.0);" +
            "lit+=vec3(cf*coat)*uSunColor*uSun*shadow;}" +
            "vec3 refl=reflect(-v,n);" +
            "vec3 env=refl.y>0.0?mix(uHorizonLinear,uSkyLinear*0.85,smoothstep(0.0,0.45,refl.y)):" +
            "mix(uHorizonLinear*0.65,uGroundBounce*0.35,smoothstep(0.0,-0.25,refl.y));" +
            "float envW=(1.0-rough)*(1.0-rough);" +
            "lit+=env*fresnel*envW*(0.40+0.60*uAmbient);" +
            "if(water){float glitter=pow(max(dot(refl,l),0.0),180.0)*uSun*2.8;" +
            "lit+=uSunColor*glitter;" +
            "if(uNight>0.5){float shimmer=pow(max(0.0,sin(vWorldRel.z*0.19+vWorldRel.x*0.31+microData.r*5.0)*0.5+0.5),2.0);" +
            "float shore=smoothstep(-95.0,-16.0,vWorldRel.x)*0.6+0.4;" +
            "lit+=vec3(0.32,0.19,0.06)*shimmer*shore*pow(1.0-nv,2.0)*0.42;}}" +
            "if(uLocalDetail>0.5){lit+=base*(0.24*nv*(0.45+0.55*uAmbient));}" +
            "lit+=uRimMask*uRimColor*pow(1.0-nv,3.0)*(1.0-abs(n.y))*(0.35+0.65*shadow)*microData.b;" +
            "if(uHeadlight>0.01){" +
            "float fwd=vCarRel.x*uCarFwd.x+vCarRel.z*uCarFwd.y;" +
            "float lat=vCarRel.x*uCarFwd.y-vCarRel.z*uCarFwd.x;" +
            "if(fwd>1.1&&fwd<30.0&&vCarRel.y<3.2){" +
            "float cone=smoothstep(30.0,2.0,fwd);" +
            "float beamL=exp(-pow((lat+0.44)/(0.55+fwd*0.11),2.0));" +
            "float beamR=exp(-pow((lat-0.44)/(0.55+fwd*0.11),2.0));" +
            "lit+=base*vec3(1.0,0.92,0.75)*(beamL+beamR)*cone*uHeadlight*0.85;}}" +
            "if(uTunnel>0.01){float lp=abs(fract(vWorldRel.z*0.083333+0.5)-0.5)*2.0;" +
            "float pulse=smoothstep(0.65,0.0,lp);" +
            "lit+=base*vec3(1.0,0.82,0.52)*pulse*uTunnel*0.62;}" +
            "if(vColor.a>0.05){float em=4.2;" +
            "if(vColor.a<0.95){em=1.9;}" +
            "else if(base.r>base.g*3.0){em=uBrake>0.5?6.2:3.4;}" +
            "lit=mix(lit,base*em,vColor.a);}" +
            "lit=mix(lit,uFogLinear,fog);" +
            "gl_FragColor=vec4(grade(lit),1.0);}";
    private static final String SHADOW_VERTEX =
            "uniform mat4 uLightVP,uModel;attribute vec3 aPosition;" +
            "void main(){gl_Position=uLightVP*uModel*vec4(aPosition,1.0);}";
    private static final String SHADOW_FRAGMENT =
            "precision highp float;" +
            "void main(){vec2 rg=fract(gl_FragCoord.z*vec2(1.0,255.0));" +
            "rg.x-=rg.y/255.0;gl_FragColor=vec4(rg,0.0,1.0);}";
    private static final String SKY_VERTEX =
            "precision highp float;" +
            "uniform mat4 uInvVP;uniform vec3 uEye;" +
            "attribute vec3 aPosition; varying mediump vec3 vRay;" +
            "void main(){vec4 far=uInvVP*vec4(aPosition.xy,1.0,1.0);" +
            "vRay=far.xyz/far.w-uEye;gl_Position=vec4(aPosition.xy,1.0,1.0);}";
    private static final String SKY_FRAGMENT =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n" +
            "#else\nprecision mediump float;\n#endif\n" +
            "varying mediump vec3 vRay;" +
            "uniform vec3 uSkyLinear,uFogLinear,uSunDir,uSunColor,uLift,uGain;" +
            "uniform sampler2D uDetail;uniform float uNight,uDark,uTime,uExposure,uSaturation;" +
            "vec3 acesFit(vec3 x){return clamp((x*(2.51*x+0.03))/(x*(2.43*x+0.59)+0.14),0.0,1.0);}" +
            "void main(){vec3 dir=normalize(vRay);" +
            "vec3 c=mix(uFogLinear,uSkyLinear,smoothstep(-0.02,0.52,dir.y));" +
            "float cloud=texture2D(uDetail,dir.xz/max(0.18,dir.y)*0.11+vec2(uTime*0.0025,uTime*0.0012),3.0).g;" +
            "float veil=smoothstep(0.46,0.68,cloud)*smoothstep(0.14,0.42,dir.y);" +
            "c=mix(c,mix(vec3(0.95,0.88,0.78),uSunColor*0.9,0.35),veil*0.36*(1.0-uNight*0.85));" +
            "float sc=max(0.0,dot(dir,uSunDir));" +
            "float ang=max(0.0,1.0-sc);" +
            "vec3 discCol=mix(uSunColor*3.0,vec3(1.1,1.2,1.5),uNight);" +
            "float glow=pow(sc,8.0)*0.28+pow(sc,32.0)*0.55+smoothstep(0.0024,0.0007,ang)*3.0;" +
            "c+=discCol*glow*(1.0-uDark*0.9);" +
            "c*=(1.0-uDark*0.84);" +
            "vec3 m=acesFit(c*uExposure);" +
            "float luma=dot(m,vec3(0.2126,0.7152,0.0722));" +
            "m=clamp(mix(vec3(luma),m,uSaturation),0.0,1.0);" +
            "m=clamp(uLift+m*(uGain-uLift),0.0,1.0);" +
            "gl_FragColor=vec4(pow(m,vec3(1.0/2.2)),1.0);}";

    private final Context context;
    private final Frame pending = new Frame();
    private final Frame frame = new Frame();
    private final float[] projection = new float[16], view = new float[16];
    private final float[] vp = new float[16], invVp = new float[16], model = new float[16];
    private final float[] carModel = new float[16];
    private final float[] lightView = new float[16], lightProjection = new float[16];
    private final float[] lightVp = new float[16], inverseModel = new float[16];
    private final float[] normalMatrix = new float[9];
    private final float[] projected = new float[4], anchor = new float[4];
    private BearRacerMesh[] chunks, chunkLights;
    private BearRacerMesh racer, wheel, honey, shadow, flame, skyMesh;
    private final BearRacerMesh[] obstacles = new BearRacerMesh[4];
    private int courseLevel = -1;
    private int program, position, normal, color, surface, vpUniform, modelUniform;
    private int eyeUniform, ambientUniform;
    private int normalUniform, lightUniform, originUniform, localUniform, rimMaskUniform, sunUniform;
    private int textureUniform, shadowUniform, shadowEnabledUniform, shadowTexelUniform;
    private int timeUniform, detailTexture, normalTexture;
    private int microNormalUniform, fogLinearUniform, skyLinearUniform, horizonLinearUniform;
    private int sunDirUniform, sunColorUniform, groundBounceUniform, rimColorUniform;
    private int liftUniform, gainUniform, exposureUniform, saturationUniform;
    private int carPosUniform, carFwdUniform, tunnelUniform, nightUniform, headlightUniform, brakeUniform;
    private int heightFogUniform;
    private int shadowProgram, shadowPosition, shadowVpUniform, shadowModelUniform;
    private BearRacerMaterials.Shadow shadowTarget;
    private boolean depthPass;
    private int skyProgram, skyPosition, skyInvVpUniform, skyEyeUniform;
    private int skyColorUniform, skyFogUniform, skySunDirUniform, skySunColorUniform;
    private int skyLiftUniform, skyGainUniform, skyExposureUniform, skySaturationUniform;
    private int skyNightUniform, skyDarkUniform, skyDetailUniform, skyTimeUniform;
    private int width, height;
    private float cameraX, cameraY, cameraDistance, fov = 60, tunnelLight, bodyPitch, cameraBank;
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
        chunkLights = null;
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
            ambientUniform = GLES20.glGetUniformLocation(program, "uAmbient");
            normalUniform = GLES20.glGetUniformLocation(program, "uNormal");
            lightUniform = GLES20.glGetUniformLocation(program, "uLightVP");
            originUniform = GLES20.glGetUniformLocation(program, "uOrigin");
            localUniform = GLES20.glGetUniformLocation(program, "uLocalDetail");
            rimMaskUniform = GLES20.glGetUniformLocation(program, "uRimMask");
            sunUniform = GLES20.glGetUniformLocation(program, "uSun");
            textureUniform = GLES20.glGetUniformLocation(program, "uDetail");
            shadowUniform = GLES20.glGetUniformLocation(program, "uShadow");
            shadowEnabledUniform = GLES20.glGetUniformLocation(program, "uShadowEnabled");
            shadowTexelUniform = GLES20.glGetUniformLocation(program, "uShadowTexel");
            timeUniform = GLES20.glGetUniformLocation(program, "uTime");
            microNormalUniform = GLES20.glGetUniformLocation(program, "uMicroNormal");
            fogLinearUniform = GLES20.glGetUniformLocation(program, "uFogLinear");
            skyLinearUniform = GLES20.glGetUniformLocation(program, "uSkyLinear");
            horizonLinearUniform = GLES20.glGetUniformLocation(program, "uHorizonLinear");
            sunDirUniform = GLES20.glGetUniformLocation(program, "uSunDir");
            sunColorUniform = GLES20.glGetUniformLocation(program, "uSunColor");
            groundBounceUniform = GLES20.glGetUniformLocation(program, "uGroundBounce");
            rimColorUniform = GLES20.glGetUniformLocation(program, "uRimColor");
            liftUniform = GLES20.glGetUniformLocation(program, "uLift");
            gainUniform = GLES20.glGetUniformLocation(program, "uGain");
            exposureUniform = GLES20.glGetUniformLocation(program, "uExposure");
            saturationUniform = GLES20.glGetUniformLocation(program, "uSaturation");
            carPosUniform = GLES20.glGetUniformLocation(program, "uCarPos");
            carFwdUniform = GLES20.glGetUniformLocation(program, "uCarFwd");
            tunnelUniform = GLES20.glGetUniformLocation(program, "uTunnel");
            nightUniform = GLES20.glGetUniformLocation(program, "uNight");
            headlightUniform = GLES20.glGetUniformLocation(program, "uHeadlight");
            brakeUniform = GLES20.glGetUniformLocation(program, "uBrake");
            heightFogUniform = GLES20.glGetUniformLocation(program, "uHeightFog");

            skyProgram = GLES20.glCreateProgram();
            GLES20.glAttachShader(skyProgram, shader(GLES20.GL_VERTEX_SHADER, SKY_VERTEX));
            GLES20.glAttachShader(skyProgram, shader(GLES20.GL_FRAGMENT_SHADER, SKY_FRAGMENT));
            GLES20.glLinkProgram(skyProgram);
            GLES20.glGetProgramiv(skyProgram, GLES20.GL_LINK_STATUS, status, 0);
            if (status[0] == 0) throw new IllegalStateException(GLES20.glGetProgramInfoLog(skyProgram));
            skyPosition = GLES20.glGetAttribLocation(skyProgram, "aPosition");
            skyInvVpUniform = GLES20.glGetUniformLocation(skyProgram, "uInvVP");
            skyEyeUniform = GLES20.glGetUniformLocation(skyProgram, "uEye");
            skyColorUniform = GLES20.glGetUniformLocation(skyProgram, "uSkyLinear");
            skyFogUniform = GLES20.glGetUniformLocation(skyProgram, "uFogLinear");
            skySunDirUniform = GLES20.glGetUniformLocation(skyProgram, "uSunDir");
            skySunColorUniform = GLES20.glGetUniformLocation(skyProgram, "uSunColor");
            skyLiftUniform = GLES20.glGetUniformLocation(skyProgram, "uLift");
            skyGainUniform = GLES20.glGetUniformLocation(skyProgram, "uGain");
            skyExposureUniform = GLES20.glGetUniformLocation(skyProgram, "uExposure");
            skySaturationUniform = GLES20.glGetUniformLocation(skyProgram, "uSaturation");
            skyNightUniform = GLES20.glGetUniformLocation(skyProgram, "uNight");
            skyDarkUniform = GLES20.glGetUniformLocation(skyProgram, "uDark");
            skyDetailUniform = GLES20.glGetUniformLocation(skyProgram, "uDetail");
            skyTimeUniform = GLES20.glGetUniformLocation(skyProgram, "uTime");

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
                for (int i = 0; i < 16 && GLES20.glGetError() != GLES20.GL_NO_ERROR; i++) { }
                Log.w(TAG, "Optional shadow program unavailable; using contact shadows", e);
            }
            BearRacerMesh.Builder sky = new BearRacerMesh.Builder();
            sky.quad(-1, -1, 0, 1, -1, 0, 1, 1, 0, -1, 1, 0, 0xffffff, 1);
            skyMesh = sky.upload();
            try {
                racer = loadModel("racer-body");
                wheel = loadModel("racer-wheel");
                checkGl();
            } catch (Exception e) {
                if (racer != null) racer.release();
                if (wheel != null) wheel.release();
                wheel = null;
                for (int i = 0; i < 16 && GLES20.glGetError() != GLES20.GL_NO_ERROR; i++) { }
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
        try (InputStream input = context.getAssets().open("bear-racer/" + name + ".brm")) {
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
            float dt = lastNanos == 0 ? 1f / 60 : Math.min(.05f, (now - lastNanos) / 1e9f);
            lastNanos = now;
            drawWorld(dt);
            checkGl();
        } catch (RuntimeException | OutOfMemoryError e) {
            fail(e);
        }
    }

    private void loadCourse(int level) {
        if (chunks != null) for (BearRacerMesh chunk : chunks) chunk.release();
        if (chunkLights != null) for (BearRacerMesh l : chunkLights) if (l != null) l.release();
        int count = (int) Math.ceil((BearRacerBoard.goal(level) + 360) / BearRacerCourse.CHUNK);
        chunks = new BearRacerMesh[count];
        chunkLights = new BearRacerMesh[count];
        for (int i = 0; i < count; i++) {
            chunks[i] = BearRacerCourse.build(level, i);
            chunkLights[i] = BearRacerCourse.buildLights(level, i);
        }
        courseLevel = level;
        cameraSet = false;
    }

    private void drawWorld(float dt) {
        int lvl = Math.max(0, Math.min(3, frame.level));
        float distance = frame.distance;
        float carZ = distance + BearRacerBoard.PLAYER_DEPTH;
        float carX = BearRacerCourse.center(lvl, carZ)
                + frame.x * BearRacerBoard.ROAD_HALF_WIDTH;
        float carY = BearRacerCourse.height(carZ);
        float targetX = BearRacerCourse.center(lvl, distance) + frame.x * 3.8f;
        float targetY = carY + 3.45f;
        if (!cameraSet || Math.abs(cameraDistance - distance) > 12) {
            cameraX = targetX; cameraY = targetY;
            cameraDistance = distance; cameraSet = true;
        }
        cameraX = damp(cameraX, targetX, 6.5f, dt);
        cameraY = damp(cameraY, targetY, 7f, dt);
        cameraDistance = distance; // forward travel never lags behind the collider
        fov = damp(fov, frame.boost ? 66 : 60, 3.5f, dt);
        bodyPitch = damp(bodyPitch, frame.brake ? 1.8f : frame.boost ? -1.4f : 0, 6f, dt);
        cameraBank = damp(cameraBank, Math.max(-2.2f, Math.min(2.2f, -frame.steer * 1.1f)), 5f, dt);
        float tunnel = BearRacerBoard.zoneAt(lvl, distance)
                == BearRacerBoard.Zone.TUNNEL ? 1 : 0;
        tunnelLight = damp(tunnelLight, tunnel, 2.4f, dt);
        float[] sunVec = SUN_DIR[lvl];
        updateLight(lvl, distance, sunVec);
        if (shadowTarget != null) {
            GLES20.glDisable(GLES20.GL_DITHER); // Preserve packed depth bytes.
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, shadowTarget.framebuffer);
            GLES20.glViewport(0, 0, shadowTarget.size, shadowTarget.size);
            GLES20.glClearColor(1, 1, 1, 1);
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
            GLES20.glUseProgram(shadowProgram);
            GLES20.glUniformMatrix4fv(shadowVpUniform, 1, false, lightVp, 0);
            drawScene(true, distance, carX, carY, carZ);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            GLES20.glEnable(GLES20.GL_DITHER);
        }
        GLES20.glViewport(0, 0, width, height);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, detailTexture);
        int sky = BearRacerCourse.SKY[lvl], fog = BearRacerCourse.FOG[lvl];
        float skyR = linear(channel(sky, 16)), skyG = linear(channel(sky, 8)), skyB = linear(channel(sky, 0));
        float fogR = linear(channel(fog, 16)) * (1 - .62f * tunnelLight);
        float fogG = linear(channel(fog, 8)) * (1 - .62f * tunnelLight);
        float fogB = linear(channel(fog, 0)) * (1 - .58f * tunnelLight);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        Matrix.perspectiveM(projection, 0, fov, (float) width / height, .35f, 390);
        float lookZ = distance + 24;
        float lookX = BearRacerCourse.center(lvl, lookZ) + frame.x * 1.9f;
        float bump = frame.crash > 0 ? (float) Math.sin(frame.time * 60) * frame.crash * .07f : 0;
        float bankRad = (float) Math.toRadians(cameraBank);
        float eyeX = cameraX + bump, eyeZ = distance - 6.8f;
        // Course +X means driver's right and +Z means forward. Mirror into
        // OpenGL's right-handed view so pressing RIGHT also moves screen-right.
        Matrix.setLookAtM(view, 0, -eyeX, cameraY, eyeZ,
                -lookX, carY + 1.05f, lookZ, -(float) Math.sin(bankRad), (float) Math.cos(bankRad), 0);
        Matrix.scaleM(view, 0, -1, 1, 1);
        Matrix.multiplyMM(vp, 0, projection, 0, view, 0);
        Matrix.invertM(invVp, 0, vp, 0);

        float origX = (float) Math.floor(cameraX / 24) * 24;
        float origZ = (float) Math.floor(distance / 24) * 24;
        float carYawRad = (float) Math.toRadians(tangent(lvl, carZ) + frame.steer * 5.5f);
        GLES20.glUseProgram(program);
        GLES20.glUniformMatrix4fv(vpUniform, 1, false, vp, 0);
        GLES20.glUniformMatrix4fv(lightUniform, 1, false, lightVp, 0);
        GLES20.glUniform3f(eyeUniform, eyeX, cameraY, eyeZ);
        // 24 m rebasing keeps fragment coordinates small while staying an exact
        // integer multiple of both power-of-two detail scales and 12 m lamp spacing.
        GLES20.glUniform3f(originUniform, origX, 0, origZ);
        GLES20.glUniform3f(carPosUniform, carX, carY, carZ);
        GLES20.glUniform2f(carFwdUniform, (float) Math.sin(carYawRad), (float) Math.cos(carYawRad));
        GLES20.glUniform3f(fogLinearUniform, fogR, fogG, fogB);
        GLES20.glUniform3f(skyLinearUniform, skyR, skyG, skyB);
        GLES20.glUniform3f(horizonLinearUniform,
                (fogR * .65f + skyR * .35f), (fogG * .65f + skyG * .35f), (fogB * .65f + skyB * .35f));
        GLES20.glUniform3f(sunDirUniform, sunVec[0], sunVec[1], sunVec[2]);
        GLES20.glUniform3f(sunColorUniform, SUN_COLOR[lvl][0], SUN_COLOR[lvl][1], SUN_COLOR[lvl][2]);
        GLES20.glUniform3f(groundBounceUniform, GROUND_BOUNCE[lvl][0], GROUND_BOUNCE[lvl][1], GROUND_BOUNCE[lvl][2]);
        GLES20.glUniform3f(rimColorUniform, RIM_COLOR[lvl][0], RIM_COLOR[lvl][1], RIM_COLOR[lvl][2]);
        GLES20.glUniform3f(liftUniform, LIFT[lvl][0], LIFT[lvl][1], LIFT[lvl][2]);
        GLES20.glUniform3f(gainUniform, GAIN[lvl][0], GAIN[lvl][1], GAIN[lvl][2]);
        GLES20.glUniform1f(exposureUniform, EXPOSURE[lvl]);
        GLES20.glUniform1f(saturationUniform, SATURATION[lvl]);
        GLES20.glUniform1f(ambientUniform, AMBIENT_BASE[lvl] * (1f - .28f * tunnelLight));
        GLES20.glUniform1f(sunUniform, SUN_BASE[lvl] * (1f - .95f * tunnelLight));
        GLES20.glUniform1f(timeUniform, frame.time);
        GLES20.glUniform1f(tunnelUniform, tunnelLight);
        GLES20.glUniform1f(nightUniform, lvl == 3 ? 1f : 0f);
        GLES20.glUniform1f(headlightUniform, Math.max(tunnelLight, lvl == 3 ? .95f : 0f));
        GLES20.glUniform1f(brakeUniform, frame.brake ? 1f : 0f);
        GLES20.glUniform1f(heightFogUniform, HEIGHT_FOG[lvl]);
        GLES20.glUniform1i(textureUniform, 0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,
                shadowTarget == null ? detailTexture : shadowTarget.texture);
        GLES20.glUniform1i(shadowUniform, 1);
        GLES20.glUniform1f(shadowEnabledUniform, shadowTarget == null ? 0 : 1 - tunnelLight);
        GLES20.glUniform1f(shadowTexelUniform, shadowTarget == null ? 0 : 1f / shadowTarget.size);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, normalTexture);
        GLES20.glUniform1i(microNormalUniform, 2);

        drawScene(false, distance, carX, carY, carZ);
        drawSky(lvl, skyR, skyG, skyB, fogR, fogG, fogB, sunVec, eyeX, cameraY, eyeZ);

        anchor[0] = carX; anchor[1] = carY; anchor[2] = carZ; anchor[3] = 1;
        Matrix.multiplyMV(projected, 0, vp, 0, anchor, 0);
        if (projected[3] > .01f) {
            playerScreenX = (projected[0] / projected[3] + 1) * 960;
            playerScreenY = (1 - projected[1] / projected[3]) * 540;
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
    }

    private void drawSky(int lvl, float skyR, float skyG, float skyB,
            float fogR, float fogG, float fogB, float[] sunVec,
            float eyeX, float eyeY, float eyeZ) {
        GLES20.glDepthFunc(GLES20.GL_LEQUAL);
        GLES20.glDepthMask(false);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, detailTexture);
        GLES20.glUseProgram(skyProgram);
        GLES20.glUniformMatrix4fv(skyInvVpUniform, 1, false, invVp, 0);
        GLES20.glUniform3f(skyEyeUniform, eyeX, eyeY, eyeZ);
        GLES20.glUniform3f(skyColorUniform, skyR, skyG, skyB);
        GLES20.glUniform3f(skyFogUniform, fogR, fogG, fogB);
        GLES20.glUniform3f(skySunDirUniform, sunVec[0], sunVec[1], sunVec[2]);
        GLES20.glUniform3f(skySunColorUniform, SUN_COLOR[lvl][0], SUN_COLOR[lvl][1], SUN_COLOR[lvl][2]);
        GLES20.glUniform3f(skyLiftUniform, LIFT[lvl][0], LIFT[lvl][1], LIFT[lvl][2]);
        GLES20.glUniform3f(skyGainUniform, GAIN[lvl][0], GAIN[lvl][1], GAIN[lvl][2]);
        GLES20.glUniform1f(skyExposureUniform, EXPOSURE[lvl]);
        GLES20.glUniform1f(skySaturationUniform, SATURATION[lvl]);
        GLES20.glUniform1f(skyNightUniform, lvl == 3 ? 1 : 0);
        GLES20.glUniform1f(skyDarkUniform, tunnelLight);
        GLES20.glUniform1i(skyDetailUniform, 0);
        GLES20.glUniform1f(skyTimeUniform, frame.time);
        GLES20.glEnableVertexAttribArray(skyPosition);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, skyMesh.bufferId());
        GLES20.glVertexAttribPointer(skyPosition, 3, GLES20.GL_FLOAT, false, BearRacerMesh.STRIDE, 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6);
        GLES20.glDisableVertexAttribArray(skyPosition);
        GLES20.glDepthMask(true);
        GLES20.glDepthFunc(GLES20.GL_LESS);
    }

    private void updateLight(int lvl, float distance, float[] sunVec) {
        float z = distance + 18, x = BearRacerCourse.center(lvl, z);
        Matrix.setLookAtM(lightView, 0,
                x + sunVec[0] * 95f, 1f + sunVec[1] * 95f, z + sunVec[2] * 95f,
                x, 1, z, 0, 1, 0);
        Matrix.orthoM(lightProjection, 0, -24, 24, -24, 24, 10, 210);
        Matrix.multiplyMM(lightVp, 0, lightProjection, 0, lightView, 0);
        // Quantize the light-space origin to texels to reduce shadow crawling.
        if (shadowTarget != null) {
            float step = 2f / shadowTarget.size;
            lightVp[12] = Math.round(lightVp[12] / step) * step;
            lightVp[13] = Math.round(lightVp[13] / step) * step;
        }
    }

    private void drawScene(boolean depth, float distance, float carX, float carY, float carZ) {
        depthPass = depth;
        GLES20.glEnableVertexAttribArray(depth ? shadowPosition : position);
        if (!depth) {
            GLES20.glEnableVertexAttribArray(normal);
            GLES20.glEnableVertexAttribArray(color);
            GLES20.glEnableVertexAttribArray(surface);
            GLES20.glUniform1f(localUniform, 0);
            GLES20.glUniform1f(rimMaskUniform, 0);
        }
        Matrix.setIdentityM(model, 0);
        setModel();
        int first = Math.max(0, (int) (distance - 30) / BearRacerCourse.CHUNK);
        int last = Math.min(chunks.length - 1, (int) (distance + (depth ? 125 : 330)) / BearRacerCourse.CHUNK);
        for (int i = first; i <= last; i++) drawMesh(chunks[i]);
        if (!depth && chunkLights != null) {
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE);
            GLES20.glDepthMask(false);
            for (int i = first; i <= last; i++) {
                if (chunkLights[i] != null) drawMesh(chunkLights[i]);
            }
            GLES20.glDepthMask(true);
            GLES20.glDisable(GLES20.GL_BLEND);
        }
        if (!depth) {
            GLES20.glUniform1f(localUniform, 1);
            GLES20.glUniform1f(rimMaskUniform, 1);
        }
        for (int i = 0; i < frame.obstacleCount; i++) {
            float z = frame.obstacleZ[i];
            if (frame.obstacleGone[i] || z < distance - 4 || z > distance + (depth ? 125 : 290)) continue;
            float x = BearRacerCourse.center(frame.level, z) + frame.obstacleLane[i] * 6;
            if (!depth) contact(x, BearRacerCourse.height(z), z, 1.2f, 1.1f);
            object(obstacles[frame.obstacleType[i]], x, BearRacerCourse.height(z), z,
                    tangent(frame.level, z), 1, 1, 1);
        }
        for (int i = 0; i < frame.pickupCount; i++) {
            float z = frame.pickupZ[i];
            if (frame.pickupGone[i] || z < distance - 4 || z > distance + (depth ? 125 : 250)) continue;
            float x = BearRacerCourse.center(frame.level, z) + frame.pickupLane[i] * 6;
            if (!depth) contact(x, BearRacerCourse.height(z), z, .52f, .52f);
            object(honey, x, BearRacerCourse.height(z) + .65f
                    + (float) Math.sin(frame.time * 3 + i) * .10f, z, frame.time * 35, 1, 1, 1);
        }
        if (!depth) contact(carX, carY, carZ, 1.02f, 1.8f);
        Matrix.setIdentityM(model, 0);
        Matrix.translateM(model, 0, carX, carY, carZ);
        Matrix.rotateM(model, 0, tangent(frame.level, carZ) + frame.steer * 5.5f, 0, 1, 0);
        Matrix.rotateM(model, 0, Math.max(-4.2f, Math.min(4.2f, -frame.steer * 2.2f)), 0, 0, 1);
        Matrix.rotateM(model, 0, bodyPitch, 1, 0, 0);
        if (frame.crash > 0) Matrix.rotateM(model, 0,
                (float) Math.sin(frame.crash * 7) * frame.crash * 12, 0, 1, 0);
        setModel();
        drawMesh(racer);
        if (wheel != null) {
            System.arraycopy(model, 0, carModel, 0, 16);
            float roll = (float) ((frame.distance / .40f * 180 / Math.PI) % 360);
            float steer = Math.max(-18, Math.min(18, frame.steer * 9));
            for (int side = -1; side <= 1; side += 2) for (int axle = 0; axle < 2; axle++) {
                System.arraycopy(carModel, 0, model, 0, 16);
                Matrix.translateM(model, 0, side * .76f, .43f, axle == 0 ? .96f : -1f);
                if (axle == 0) Matrix.rotateM(model, 0, steer, 0, 1, 0);
                Matrix.rotateM(model, 0, roll, 1, 0, 0);
                Matrix.scaleM(model, 0, side, 1, 1);
                setModel();
                drawMesh(wheel);
            }
            if (!depth && frame.boost && flame != null) {
                GLES20.glEnable(GLES20.GL_BLEND);
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE);
                GLES20.glDepthMask(false);
                float pulse = .85f + .35f * (float) Math.sin(frame.time * 48);
                for (int side = -1; side <= 1; side += 2) {
                    System.arraycopy(carModel, 0, model, 0, 16);
                    Matrix.translateM(model, 0, side * .43f, .39f, -1.60f);
                    Matrix.scaleM(model, 0, 1, 1, pulse);
                    setModel();
                    drawMesh(flame);
                }
                GLES20.glDepthMask(true);
                GLES20.glDisable(GLES20.GL_BLEND);
            }
        }
        GLES20.glDisableVertexAttribArray(depth ? shadowPosition : position);
        if (!depth) {
            GLES20.glDisableVertexAttribArray(normal);
            GLES20.glDisableVertexAttribArray(color);
            GLES20.glDisableVertexAttribArray(surface);
        }
    }

    private void contact(float x, float y, float z, float sx, float sz) {
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glDepthMask(false);
        object(shadow, x, y + .024f, z, 0, sx, 1, sz);
        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_BLEND);
    }

    private void setModel() {
        GLES20.glUniformMatrix4fv(depthPass ? shadowModelUniform : modelUniform, 1, false, model, 0);
        if (!depthPass) {
            Matrix.invertM(inverseModel, 0, model, 0);
            for (int c = 0; c < 3; c++) for (int r = 0; r < 3; r++) {
                normalMatrix[c * 3 + r] = inverseModel[r * 4 + c];
            }
            GLES20.glUniformMatrix3fv(normalUniform, 1, false, normalMatrix, 0);
        }
    }

    private void drawMesh(BearRacerMesh mesh) {
        if (depthPass) mesh.drawDepth(shadowPosition);
        else mesh.draw(position, normal, color, surface);
    }

    private void object(BearRacerMesh mesh, float x, float y, float z, float rotation,
            float sx, float sy, float sz) {
        Matrix.setIdentityM(model, 0);
        Matrix.translateM(model, 0, x, y, z);
        Matrix.rotateM(model, 0, rotation, 0, 1, 0);
        Matrix.scaleM(model, 0, sx, sy, sz);
        setModel();
        drawMesh(mesh);
    }

    private void createObjects() {
        for (int type = 0; type < 4; type++) {
            BearRacerMesh.Builder b = new BearRacerMesh.Builder();
            b.surface(type == 0 ? BearRacerMesh.STONE : type == 3 ? BearRacerMesh.WOOD :
                    BearRacerMesh.PAINT, type == 0 ? .94f : type == 3 ? .83f : .48f, 0, type == 3 ? 1 : 2);
            float half = BearRacerBoard.obstacleHalfWidth(type);
            if (type == 0) {
                b.ellipsoid(-half * .35f, .47f, 0, half * .65f, .55f, .59f, 0xff858478, 12, 7);
                b.ellipsoid(half * .40f, .39f, .05f, half * .60f, .46f, .55f, 0xff9a9889, 10, 6);
                b.ellipsoid(0, .89f, -.04f, half * .55f, .63f, .49f, 0xff929082, 12, 7);
            } else if (type == 1) {
                b.surface(BearRacerMesh.RUBBER, .94f, 0, 4);
                b.boxAO(0, 0, 0, half * 2, .12f, 1.25f, 0xff21262c, 0xff343c43);
                b.surface(BearRacerMesh.PAINT, .34f, 0, 2);
                b.coneSmooth(0, .1f, 0, half * .9f, 1.6f, 0xffb85c24, 0xfff0873d, 20);
                for (float base : new float[]{.56f, 1.02f}) {
                    float r = half * .9f * (1 - (base - .1f) / 1.6f);
                    float t = half * .9f * (1 - (base + .18f - .1f) / 1.6f);
                    b.frustumSmooth(0, base, 0, r + .008f, t + .008f, .18f, 0xfff8e5be, 0xfff8e5be, 20);
                }
            } else if (type == 2) {
                b.boxAO(-.77f, 0, 0, .15f, 1.4f, 1.25f, 0xff404648, 0xff6b7474);
                b.boxAO(.77f, 0, 0, .15f, 1.4f, 1.25f, 0xff404648, 0xff6b7474);
                b.boxAO(0, .55f, 0, half * 2, .72f, .38f, 0xffc6943a, 0xffedb955);
                for (int i = 0; i < 4; i++) b.box(-.78f + i * .5f, .60f, -.20f, .20f, .62f, .025f, 0xff303638);
                for (int side : new int[]{-1, 1}) {
                    b.box(side * .77f, 0, -.37f, .25f, .11f, .55f, 0xff3a4346);
                    b.box(side * .77f, 0, .37f, .25f, .11f, .55f, 0xff3a4346);
                    b.ellipsoid(side * .77f, 1.4f, 0, .12f, .12f, .12f, 0xffffd078, 12, 7);
                }
            } else {
                b.boxAO(0, 0, 0, half * 2, 1.25f, 1.3f, 0xff7e5c35, 0xffb68b55);
                b.box(0, .57f, -.66f, half * 2, .10f, .03f, 0xffe2bb7a);
                b.box(0, 0, -.67f, .10f, 1.25f, .03f, 0xffdfb071);
                for (int side : new int[]{-1, 1}) {
                    b.box(side * (half - .06f), 0, -.62f, .12f, 1.25f, .06f, 0xffdfb071);
                }
                b.tube(-half + .1f, .08f, -.64f, half - .1f, 1.14f, -.64f, .04f, 0xffdfb071, 6);
            }
            obstacles[type] = b.upload();
        }
        BearRacerMesh.Builder b = new BearRacerMesh.Builder();
        b.surface(BearRacerMesh.PAINT, .24f, .05f, 2);
        b.frustumSmooth(0, 0, 0, .31f, .38f, .17f, 0xffb8781d, 0xffdf9b2e, 24);
        b.frustumSmooth(0, .17f, 0, .38f, .34f, .52f, 0xffdf9b2e, 0xfff0b440, 24);
        b.frustumSmooth(0, .69f, 0, .34f, .30f, .08f, 0xfff0b440, 0xfff8ca5e, 24);
        b.surface(BearRacerMesh.WOOD, .64f, 0, 2);
        b.frustumSmooth(0, .77f, 0, .38f, .38f, .10f, 0xffbc934b, 0xffe4ba68, 24);
        b.surface(BearRacerMesh.PAINT, .24f, 0, 2);
        b.box(0, .24f, -.371f, .36f, .28f, .014f, 0xfff7dc96);
        b.box(0, .33f, -.380f, .14f, .10f, .008f, 0xffd6821c);
        for (int side : new int[]{-1, 1}) b.ellipsoid(side * .18f, .58f, -.30f,
                .055f, .14f, .055f, 0xfff7bf3c, 12, 7);
        honey = b.upload();
        b = new BearRacerMesh.Builder();
        b.surface(BearRacerMesh.CONTACT, 1, 0, 1);
        for (int i = 0; i < 20; i++) {
            double a = i * Math.PI / 10, next = (i + 1) * Math.PI / 10;
            b.triangle(0, 0, 0, (float) Math.cos(a), 0, (float) Math.sin(a),
                    (float) Math.cos(next), 0, (float) Math.sin(next), 0xff222a2e, .05f);
        }
        shadow = b.upload();
        b = new BearRacerMesh.Builder();
        b.surface(BearRacerMesh.LIGHTPOOL, 1, 0, 1);
        for (int i = 0; i < 12; i++) {
            double a = i * Math.PI * 2 / 12, n = (i + 1) * Math.PI * 2 / 12;
            float r = .074f;
            b.triangle((float) Math.cos(a) * r, (float) Math.sin(a) * r, 0,
                    (float) Math.cos(n) * r, (float) Math.sin(n) * r, 0,
                    0, 0, -.52f, 0xff5ac8ff, 1f);
            float r2 = .044f;
            b.triangle((float) Math.cos(a) * r2, (float) Math.sin(a) * r2, 0,
                    (float) Math.cos(n) * r2, (float) Math.sin(n) * r2, 0,
                    0, 0, -.32f, 0xffffea94, 1f);
        }
        flame = b.upload();
    }

    private static float tangent(int level, float z) {
        return (float) Math.toDegrees(Math.atan2(
                BearRacerCourse.center(level, z + 1) - BearRacerCourse.center(level, z - 1), 2));
    }

    private static float[] normalizeVec(float x, float y, float z) {
        float len = (float) Math.sqrt(x * x + y * y + z * z);
        return new float[]{x / len, y / len, z / len};
    }

    private static float channel(int color, int shift) { return ((color >> shift) & 255) / 255f; }
    private static float linear(float value) { return (float) Math.pow(value, 2.2); }
    private static float damp(float value, float target, float rate, float dt) {
        return value + (target - value) * (1 - (float) Math.exp(-rate * dt));
    }
    private static void checkGl() {
        int error = GLES20.glGetError();
        if (error != GLES20.GL_NO_ERROR) throw new IllegalStateException("GL error " + error);
    }
    void fail(Throwable error) {
        failed = true;
        ready = false;
        Log.e(TAG, "Realtime renderer failed; restoring Canvas renderer", error);
    }

    private static final class Frame {
        static final int CAPACITY = 256;
        int level, phase, obstacleCount, pickupCount;
        float distance, x, speed, steer, time, crash;
        boolean boost, brake;
        final float[] obstacleZ = new float[CAPACITY], obstacleLane = new float[CAPACITY];
        final int[] obstacleType = new int[CAPACITY];
        final boolean[] obstacleGone = new boolean[CAPACITY];
        final float[] pickupZ = new float[CAPACITY], pickupLane = new float[CAPACITY];
        final boolean[] pickupGone = new boolean[CAPACITY];

        void copy(Frame other) {
            level = other.level; phase = other.phase; distance = other.distance; x = other.x;
            speed = other.speed; steer = other.steer; time = other.time; crash = other.crash;
            boost = other.boost; brake = other.brake;
            obstacleCount = other.obstacleCount; pickupCount = other.pickupCount;
            System.arraycopy(other.obstacleZ, 0, obstacleZ, 0, obstacleCount);
            System.arraycopy(other.obstacleLane, 0, obstacleLane, 0, obstacleCount);
            System.arraycopy(other.obstacleType, 0, obstacleType, 0, obstacleCount);
            System.arraycopy(other.obstacleGone, 0, obstacleGone, 0, obstacleCount);
            System.arraycopy(other.pickupZ, 0, pickupZ, 0, pickupCount);
            System.arraycopy(other.pickupLane, 0, pickupLane, 0, pickupCount);
            System.arraycopy(other.pickupGone, 0, pickupGone, 0, pickupCount);
        }
    }
}
