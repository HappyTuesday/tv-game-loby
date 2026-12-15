package tv.gamelobby.android;

import android.content.Context;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.util.Log;

import java.io.InputStream;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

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
    private static final float[] HEIGHT_FOG = {0.0f, 0.14f, 0.58f, 0.20f};
    private static final float[] HEIGHT_FOG_BASE = {0.0f, -1.0f, -23.0f, -1.5f};
    private static final float[] HEIGHT_FOG_RATE = {0.15f, 0.22f, 0.12f, 0.20f};
    private static final float[] BLOOM_STRENGTH = {0.22f, 0.18f, 0.22f, 0.32f};

    // Scale eye vectors before the varying boundary: mediump length must not
    // square hundreds of metres, or underflow at the near plane.
    private static final String VERTEX =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n" +
            "#else\nprecision mediump float;\n#endif\n" +
            "uniform highp mat4 uVP,uModel,uLightVP; uniform mat3 uNormal;" +
            "uniform highp vec3 uEye,uOrigin,uCarPos; uniform float uLocalDetail;" +
            "attribute highp vec3 aPosition; attribute vec3 aNormal;" +
            "attribute vec4 aColor,aSurface; attribute vec2 aUv;" +
            "varying vec4 vColor,vSurface,vShadow;" +
            "varying vec3 vNormal,vToEye,vDetail,vWorldRel,vCarRel; varying vec2 vUv;" +
            "void main(){highp vec4 world=uModel*vec4(aPosition,1.0);" +
            "vNormal=normalize(uNormal*aNormal);vColor=aColor;vSurface=aSurface;vUv=aUv;" +
            "vToEye=(uEye-world.xyz)*0.0625;" +
            "vWorldRel=world.xyz-uOrigin;" +
            "vCarRel=world.xyz-uCarPos;" +
            "vDetail=mix(vWorldRel,aPosition,uLocalDetail)*aSurface.w;" +
            "vShadow=uLightVP*world;gl_Position=uVP*world;}";
    private static final String FRAGMENT =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n" +
            "#else\nprecision mediump float;\n#endif\n" +
            "varying vec4 vColor,vSurface,vShadow;varying vec3 vNormal,vToEye,vDetail,vWorldRel,vCarRel;varying vec2 vUv;" +
            "uniform sampler2D uDetail,uMicroNormal,uShadow,uAlbedoAtlas,uFoliageRgb,uFoliageAlpha,uSkylineRefl;" +
            "uniform vec3 uFogLinear,uSkyLinear,uHorizonLinear,uSunDir,uSunColor,uGroundBounce,uRimColor,uLift,uGain;" +
            "uniform vec2 uCarFwd;" +
            "uniform float uAmbient,uSun,uShadowEnabled,uShadowTexel,uTime,uExposure,uSaturation;" +
            "uniform float uTunnel,uNight,uHeadlight,uBrake,uHeightFog,uHeightFogBase,uHeightFogRate;" +
            "uniform float uLocalDetail,uRimMask,uAlphaToCoverage,uSimple,uOriginZ;" +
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
            "fog=clamp(max(fog,uHeightFog*exp(-max(0.0,vWorldRel.y-uHeightFogBase)*uHeightFogRate)*smoothstep(22.0,145.0,dist)),0.0,1.0);" +
            "if(vSurface.x>10.5){float radial=smoothstep(0.0,1.0,vColor.a);" +
            "float falloff=abs(vNormal.y)>0.5?radial*radial*0.42:pow(radial,2.6)*0.62;" +
            "gl_FragColor=vec4(pow(vColor.rgb,vec3(2.2))*falloff*(1.0-fog),1.0);return;}" +
            "if(vSurface.x>9.5){float fade=1.0-uShadowEnabled*0.82;" +
            "float alpha=(1.0-smoothstep(0.12,1.0,length(vDetail.xz)))*0.36*fade;" +
            "gl_FragColor=vec4(grade(mix(vec3(0.015,0.02,0.024),uFogLinear,fog)),alpha*(1.0-fog));return;}" +
            "float kind=vSurface.x;bool isFoliage=kind>8.5&&kind<9.5;bool hasUv=vUv.x>=0.0;" +
            "float outAlpha=1.0;vec3 atlasLin=vec3(1.0);float winGlow=0.0;" +
            "if(isFoliage&&hasUv){float fa=texture2D(uFoliageAlpha,vUv).r;" +
            "if(uAlphaToCoverage>0.5){outAlpha=clamp((fa-0.40)*2.5+0.5,0.0,1.0);if(outAlpha<0.05)discard;}" +
            "else{if(fa<0.45)discard;}" +
            "atlasLin=pow(texture2D(uFoliageRgb,vUv).rgb,vec3(2.2));}" +
            "else if(hasUv){vec3 aSrgb=texture2D(uAlbedoAtlas,vUv).rgb;atlasLin=pow(aSrgb,vec3(2.2));" +
            "if(uNight>0.5&&vUv.y<0.255){float mx=max(aSrgb.r,max(aSrgb.g,aSrgb.b));float mn=min(aSrgb.r,min(aSrgb.g,aSrgb.b));" +
            "winGlow=smoothstep(0.56,0.78,mx)*smoothstep(0.18,0.42,(mx-mn)+aSrgb.r*0.25);}}" +
            "vec3 n=normalize(vNormal),an=abs(n);vec2 uv=vDetail.xz;" +
            "vec3 tu=vec3(1.0,0.0,0.0),tv=vec3(0.0,0.0,1.0);" +
            "if(an.y<max(an.x,an.z)){if(an.x>an.z){uv=vDetail.zy;tu=vec3(0.0,0.0,1.0);}" +
            "else{uv=vDetail.xy;}tv=vec3(0.0,1.0,0.0);}" +
            "bool water=kind>3.5&&kind<4.5;" +
            "vec4 grain=texture2D(uDetail,uv);" +
            "vec4 microData=uSimple>0.5?vec4(0.5,0.5,1.0,0.5):(water?0.5*(texture2D(uMicroNormal,uv*0.42+vec2(uTime*0.018,uTime*0.012))+" +
            "texture2D(uMicroNormal,uv*0.71+vec2(-uTime*0.014,uTime*0.021))):texture2D(uMicroNormal,uv));" +
            "float detail=grain.r;float amount=0.022;" +
            "if(kind>0.5&&kind<1.5){amount=0.20;}" +
            "else if(kind>1.5&&kind<2.5){detail=mix(grain.r,grain.g,0.5);amount=hasUv?0.06:0.22;}" +
            "else if(kind>2.5&&kind<3.5){detail=grain.b;amount=hasUv?0.06:0.28;}" +
            "else if(water){detail=grain.g;amount=0.08;}" +
            "else if(kind>4.5&&kind<5.5){detail=grain.a;amount=hasUv?0.05:0.14;}" +
            "else if(kind>5.5&&kind<6.5){amount=hasUv?0.05:0.14;}" +
            "else if(kind>6.5&&kind<7.5){detail=grain.b;amount=0.07;}" +
            "else if(kind>7.5&&kind<8.5){detail=grain.g;amount=hasUv?0.05:0.14;}" +
            "else if(isFoliage){detail=grain.a;amount=hasUv?0.04:0.20;}" +
            "if(uSimple<0.5&&!isFoliage){float micro=(water?(1.0-smoothstep(60.0,260.0,dist))*0.42:(1.0-smoothstep(14.0,105.0,dist))*amount);" +
            "tu=normalize(tu-n*dot(tu,n));tv=normalize(tv-n*dot(tv,n));" +
            "n=normalize(n+(tu*(microData.r*2.0-1.0)+tv*(microData.g*2.0-1.0))*micro);}" +
            "vec3 base=atlasLin*pow(vColor.rgb,vec3(2.2))*(1.0+(detail-0.5)*amount);" +
            "if(kind>7.5&&kind<8.5&&!hasUv&&uNight<0.5&&uHeightFog<0.1){" +
            "base*=1.0+0.055*sin(vWorldRel.z*0.62+vWorldRel.x*0.24+grain.g*4.0);}" +
            "float rough=clamp(vSurface.y+(microData.a-0.5)*0.05,0.08,1.0),metal=clamp(vSurface.z,0.0,1.0);" +
            "vec3 v=normalize(vToEye),l=uSunDir;" +
            "float nl=isFoliage?(abs(dot(n,l))*0.75+0.25):max(dot(n,l),0.0);" +
            "float nv=max(abs(dot(n,v)),0.0);" +
            "float nlGate=smoothstep(0.0,0.12,nl);" +
            "vec3 h=normalize(l+v),f0=mix(vec3(water?0.02:0.04),base,metal);" +
            "vec3 fresnel=f0+(1.0-f0)*pow(1.0-nv,5.0);" +
            "float expMain=mix(128.0,6.0,rough*rough);" +
            "float specMain=pow(max(dot(n,h),0.0),expMain)*((expMain+8.0)*0.0398)*nlGate;" +
            "float shadow=mix(visibility(nl),1.0,uTunnel);" +
            "vec3 ambient=mix(uGroundBounce,uSkyLinear*0.72,n.y*0.5+0.5)*uAmbient*microData.b;" +
            "vec3 lit=base*(ambient+uSunColor*nl*uSun*shadow)*(1.0-metal*0.72);" +
            "lit+=fresnel*specMain*uSunColor*uSun*shadow;" +
            "if(isFoliage){float sss=pow(max(0.0,dot(v,-l)),3.0)*(1.0-fog);lit+=base*uSunColor*sss*uSun*0.52;}" +
            "if(uSimple<0.5&&kind<0.5&&rough<0.24&&vColor.a<0.1){" +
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
            "if(uNight>0.5){float worldZ=uOriginZ+vWorldRel.z;" +
            "float bankMask=smoothstep(-14.0,-74.0,vCarRel.x);" +
            "float reflU=clamp(worldZ/2480.0+(microData.g-0.5)*0.009,0.0,1.0);" +
            "float reflV=clamp(0.14+(1.0-bankMask)*0.82+(microData.r-0.5)*0.24,0.04,0.96);" +
            "vec4 sr=texture2D(uSkylineRefl,vec2(reflU,reflV));" +
            "float shoreDark=1.0-0.30*smoothstep(-22.0,-12.0,vCarRel.x);" +
            "lit=lit*shoreDark+pow(sr.rgb,vec3(2.2))*sr.a*bankMask*1.25*pow(1.0-nv,1.15);" +
            "float shimmer=pow(max(0.0,sin(vWorldRel.z*0.19+vCarRel.x*0.31+microData.r*5.0)*0.5+0.5),2.0);" +
            "lit+=vec3(0.28,0.17,0.06)*shimmer*pow(1.0-nv,2.0)*0.22;}" +
            "else if(uHeightFog<0.3){float foam=smoothstep(18.0,13.0,vCarRel.x)*smoothstep(0.42,0.78,sin(vWorldRel.z*0.35+uTime*1.8+microData.r*4.0)*0.5+0.5);" +
            "lit=mix(lit,vec3(0.75,0.88,0.92)*uSun,foam*0.42);}}" +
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
            "if(winGlow>0.01){lit=mix(lit,atlasLin*1.48,winGlow);}" +
            "if(vColor.a>0.05){float em=4.2;" +
            "if(vColor.a<0.95){em=1.9;}" +
            "else if(base.r>base.g*3.0){em=uBrake>0.5?6.2:3.4;}" +
            "lit=mix(lit,base*em,vColor.a);}" +
            "lit=mix(lit,uFogLinear,fog);" +
            "gl_FragColor=vec4(grade(lit),outAlpha);}";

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

    // Selective low-res emissive Bloom pass shaders (linear radiance encoded * 0.25 into RGBA8).
    private static final String BLOOM_VERTEX =
            "uniform highp mat4 uVP,uModel;" +
            "attribute highp vec3 aPosition;attribute vec3 aNormal;attribute vec4 aColor,aSurface;attribute vec2 aUv;" +
            "varying vec3 vNormal;varying vec4 vColor,vSurface;varying vec2 vUv;" +
            "void main(){vNormal=aNormal;vColor=aColor;vSurface=aSurface;vUv=aUv;" +
            "gl_Position=uVP*(uModel*vec4(aPosition,1.0));}";
    private static final String BLOOM_FRAGMENT =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n" +
            "#else\nprecision mediump float;\n#endif\n" +
            "varying vec3 vNormal;varying vec4 vColor,vSurface;varying vec2 vUv;" +
            "uniform sampler2D uAlbedoAtlas;uniform float uNight,uBrake;" +
            "void main(){vec3 outCol=vec3(0.0);" +
            "if(vSurface.x>10.5){if(abs(vNormal.y)<0.5)outCol=pow(vColor.rgb,vec3(2.2))*smoothstep(0.0,1.0,vColor.a)*0.36;}" +
            "else if(vColor.a>0.05){vec3 base=pow(vColor.rgb,vec3(2.2));" +
            "float em=vColor.a<0.95?1.5:(base.r>base.g*3.0?(uBrake>0.5?5.5:2.8):3.2);" +
            "outCol=base*em*vColor.a*0.22;}" +
            "else if(uNight>0.5&&vUv.x>=0.0&&vUv.y<0.255){vec3 aSrgb=texture2D(uAlbedoAtlas,vUv).rgb;" +
            "float mx=max(aSrgb.r,max(aSrgb.g,aSrgb.b));float mn=min(aSrgb.r,min(aSrgb.g,aSrgb.b));" +
            "float wg=smoothstep(0.58,0.80,mx)*smoothstep(0.18,0.42,(mx-mn)+aSrgb.r*0.25);" +
            "outCol=pow(aSrgb,vec3(2.2))*wg*0.16;}" +
            "gl_FragColor=vec4(clamp(outCol,0.0,1.0),1.0);}";
    private static final String BLUR_VERTEX =
            "precision highp float;attribute vec3 aPosition;varying vec2 vUv;" +
            "void main(){vUv=aPosition.xy*0.5+0.5;gl_Position=vec4(aPosition.xy,0.0,1.0);}";
    private static final String BLUR_FRAGMENT =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n" +
            "#else\nprecision mediump float;\n#endif\n" +
            "varying vec2 vUv;uniform sampler2D uTex;uniform vec2 uStep;" +
            "void main(){vec3 s=texture2D(uTex,vUv).rgb*0.227027;" +
            "s+=(texture2D(uTex,vUv+uStep*1.3846).rgb+texture2D(uTex,vUv-uStep*1.3846).rgb)*0.316216;" +
            "s+=(texture2D(uTex,vUv+uStep*3.2307).rgb+texture2D(uTex,vUv-uStep*3.2307).rgb)*0.070270;" +
            "gl_FragColor=vec4(s,1.0);}";
    private static final String COMP_FRAGMENT =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n" +
            "#else\nprecision mediump float;\n#endif\n" +
            "varying vec2 vUv;uniform sampler2D uTex;uniform float uStrength;" +
            "void main(){vec3 b=texture2D(uTex,vUv).rgb*4.0;" +
            "b=(b/(1.0+b))*uStrength;gl_FragColor=vec4(pow(b,vec3(1.0/2.2)),1.0);}";

    private static final class ReadyChunk {
        final int gen, index;
        final BearRacerCourse.ChunkData data;

        ReadyChunk(int gen, int index, BearRacerCourse.ChunkData data) {
            this.gen = gen;
            this.index = index;
            this.data = data;
        }
    }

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

    // Streaming chunk arrays & background worker
    private BearRacerMesh[] chunks, chunkLights, chunkProps, chunkFoliage;
    private boolean[] chunkQueued;
    private BearRacerScenery scenery;
    private final ConcurrentLinkedQueue<ReadyChunk> readyChunks = new ConcurrentLinkedQueue<>();
    private final AtomicInteger courseGen = new AtomicInteger();
    private ExecutorService chunkExecutor;

    private BearRacerMesh racer, wheel, honey, shadow, flame, skyMesh;
    private final BearRacerMesh[] obstacles = new BearRacerMesh[4];
    private final BearRacerVfx vfx = new BearRacerVfx();
    private int courseLevel = -1;
    private int msaaSamples;

    // Main program handles
    private int program, position, normal, color, surface, uvAttr, vpUniform, modelUniform;
    private int eyeUniform, ambientUniform;
    private int normalUniform, lightUniform, originUniform, localUniform, rimMaskUniform, sunUniform;
    private int textureUniform, shadowUniform, shadowEnabledUniform, shadowTexelUniform;
    private int timeUniform, detailTexture, normalTexture;
    private int albedoAtlasTexture, foliageRgbTexture, foliageAlphaTexture, skylineReflTexture;
    private int albedoAtlasUniform, foliageRgbUniform, foliageAlphaUniform, skylineReflUniform;
    private int microNormalUniform, fogLinearUniform, skyLinearUniform, horizonLinearUniform;
    private int sunDirUniform, sunColorUniform, groundBounceUniform, rimColorUniform;
    private int liftUniform, gainUniform, exposureUniform, saturationUniform;
    private int carPosUniform, carFwdUniform, tunnelUniform, nightUniform, headlightUniform, brakeUniform;
    private int heightFogUniform, heightFogBaseUniform, heightFogRateUniform;
    private int a2cUniform, simpleUniform, originZUniform;

    // Shadow program handles
    private int shadowProgram, shadowPosition, shadowVpUniform, shadowModelUniform;
    private BearRacerMaterials.Shadow shadowTarget;
    private boolean depthPass;

    // Sky program handles
    private int skyProgram, skyPosition, skyInvVpUniform, skyEyeUniform;
    private int skyColorUniform, skyFogUniform, skySunDirUniform, skySunColorUniform;
    private int skyLiftUniform, skyGainUniform, skyExposureUniform, skySaturationUniform;
    private int skyNightUniform, skyDarkUniform, skyDetailUniform, skyTimeUniform;

    // Selective low-res Bloom handles
    private BearRacerMaterials.Bloom bloomTarget;
    private int bloomProgram, bloomPos, bloomNorm, bloomCol, bloomSurf, bloomUv;
    private int bloomVpUniform, bloomModelUniform, bloomAtlasUniform, bloomNightUniform, bloomBrakeUniform;
    private int blurProgram, blurPos, blurTexUniform, blurStepUniform;
    private int compProgram, compPos, compTexUniform, compStrengthUniform;

    private int width, height;
    private float cameraX, cameraY, cameraDistance, fov = 60, tunnelLight, bodyPitch, cameraBank;
    private boolean cameraSet;
    private long lastNanos;
    private final BearRacerPerf perf = new BearRacerPerf();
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
            pending.honey = board.honey();
            pending.crashes = board.crashes();
            pending.checkpoints = board.checkpoints();
            pending.energy = board.energy();
            pending.wind = board.wind();
            pending.offroad = board.offroad();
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
        perf.restart();
        courseGen.incrementAndGet();
        readyChunks.clear();
        chunks = null;
        chunkLights = null;
        chunkProps = null;
        chunkFoliage = null;
        chunkQueued = null;
        racer = null;
        wheel = null;
        shadowTarget = null;
        bloomTarget = null;
        courseLevel = -1;
        vfx.reset();
        try {
            if (scenery == null) {
                scenery = BearRacerScenery.load(context);
            }
            if (chunkExecutor == null) {
                chunkExecutor = Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "BearRacer-Course");
                    t.setDaemon(true);
                    return t;
                });
            }
            int[] sampleQuery = new int[1];
            GLES20.glGetIntegerv(GLES20.GL_SAMPLES, sampleQuery, 0);
            msaaSamples = sampleQuery[0];

            program = linkProgram(VERTEX, FRAGMENT);
            position = GLES20.glGetAttribLocation(program, "aPosition");
            normal = GLES20.glGetAttribLocation(program, "aNormal");
            color = GLES20.glGetAttribLocation(program, "aColor");
            surface = GLES20.glGetAttribLocation(program, "aSurface");
            uvAttr = GLES20.glGetAttribLocation(program, "aUv");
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
            albedoAtlasUniform = GLES20.glGetUniformLocation(program, "uAlbedoAtlas");
            foliageRgbUniform = GLES20.glGetUniformLocation(program, "uFoliageRgb");
            foliageAlphaUniform = GLES20.glGetUniformLocation(program, "uFoliageAlpha");
            skylineReflUniform = GLES20.glGetUniformLocation(program, "uSkylineRefl");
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
            heightFogBaseUniform = GLES20.glGetUniformLocation(program, "uHeightFogBase");
            heightFogRateUniform = GLES20.glGetUniformLocation(program, "uHeightFogRate");
            a2cUniform = GLES20.glGetUniformLocation(program, "uAlphaToCoverage");
            simpleUniform = GLES20.glGetUniformLocation(program, "uSimple");
            originZUniform = GLES20.glGetUniformLocation(program, "uOriginZ");

            skyProgram = linkProgram(SKY_VERTEX, SKY_FRAGMENT);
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
            albedoAtlasTexture = BearRacerMaterials.loadEtc1Atlas(
                    context, "bear-racer/world-albedo-atlas.etc1", false, 0xffffffff);
            foliageRgbTexture = BearRacerMaterials.loadEtc1Atlas(
                    context, "bear-racer/foliage-rgb.etc1", false, 0x4a8240ff);
            foliageAlphaTexture = BearRacerMaterials.loadEtc1Atlas(
                    context, "bear-racer/foliage-alpha.etc1", false, 0xffffffff);
            skylineReflTexture = BearRacerMaterials.loadRgbaAsset(
                    context, "bear-racer/bund-skyline-refl.png", false, 0x00000000);
            checkGl();

            shadowTarget = BearRacerMaterials.Shadow.create();
            try {
                if (shadowTarget != null) {
                    shadowProgram = linkProgram(SHADOW_VERTEX, SHADOW_FRAGMENT);
                    shadowPosition = GLES20.glGetAttribLocation(shadowProgram, "aPosition");
                    shadowVpUniform = GLES20.glGetUniformLocation(shadowProgram, "uLightVP");
                    shadowModelUniform = GLES20.glGetUniformLocation(shadowProgram, "uModel");
                    checkGl();
                }
            } catch (RuntimeException e) {
                shadowTarget.release();
                shadowTarget = null;
                GLES20.glDeleteProgram(shadowProgram);
                clearGlErrors();
                Log.w(TAG, "Optional shadow program unavailable; using contact shadows", e);
            }

            bloomTarget = BearRacerMaterials.Bloom.create();
            try {
                if (bloomTarget != null) {
                    bloomProgram = linkProgram(BLOOM_VERTEX, BLOOM_FRAGMENT);
                    bloomPos = GLES20.glGetAttribLocation(bloomProgram, "aPosition");
                    bloomNorm = GLES20.glGetAttribLocation(bloomProgram, "aNormal");
                    bloomCol = GLES20.glGetAttribLocation(bloomProgram, "aColor");
                    bloomSurf = GLES20.glGetAttribLocation(bloomProgram, "aSurface");
                    bloomUv = GLES20.glGetAttribLocation(bloomProgram, "aUv");
                    bloomVpUniform = GLES20.glGetUniformLocation(bloomProgram, "uVP");
                    bloomModelUniform = GLES20.glGetUniformLocation(bloomProgram, "uModel");
                    bloomAtlasUniform = GLES20.glGetUniformLocation(bloomProgram, "uAlbedoAtlas");
                    bloomNightUniform = GLES20.glGetUniformLocation(bloomProgram, "uNight");
                    bloomBrakeUniform = GLES20.glGetUniformLocation(bloomProgram, "uBrake");
                    blurProgram = linkProgram(BLUR_VERTEX, BLUR_FRAGMENT);
                    blurPos = GLES20.glGetAttribLocation(blurProgram, "aPosition");
                    blurTexUniform = GLES20.glGetUniformLocation(blurProgram, "uTex");
                    blurStepUniform = GLES20.glGetUniformLocation(blurProgram, "uStep");
                    compProgram = linkProgram(BLUR_VERTEX, COMP_FRAGMENT);
                    compPos = GLES20.glGetAttribLocation(compProgram, "aPosition");
                    compTexUniform = GLES20.glGetUniformLocation(compProgram, "uTex");
                    compStrengthUniform = GLES20.glGetUniformLocation(compProgram, "uStrength");
                    checkGl();
                }
            } catch (RuntimeException e) {
                bloomTarget.release();
                bloomTarget = null;
                clearGlErrors();
                Log.w(TAG, "Optional Bloom pass unavailable; skipping Bloom", e);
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
                clearGlErrors();
                racer = loadModel("racer");
            }
            createObjects();
            vfx.initGl();
            GLES20.glEnable(GLES20.GL_DEPTH_TEST);
            GLES20.glDisable(GLES20.GL_CULL_FACE);
            GLES20.glDisable(GLES20.GL_BLEND);
            checkGl();
            logCapabilities();
        } catch (Exception | OutOfMemoryError e) {
            fail(e);
        }
    }

    private static int linkProgram(String vert, String frag) {
        int prog = GLES20.glCreateProgram();
        GLES20.glAttachShader(prog, shader(GLES20.GL_VERTEX_SHADER, vert));
        GLES20.glAttachShader(prog, shader(GLES20.GL_FRAGMENT_SHADER, frag));
        GLES20.glLinkProgram(prog);
        int[] status = new int[1];
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0);
        if (status[0] == 0) throw new IllegalStateException(GLES20.glGetProgramInfoLog(prog));
        return prog;
    }

    private void logCapabilities() {
        try {
            String vendor = GLES20.glGetString(GLES20.GL_VENDOR);
            String renderer = GLES20.glGetString(GLES20.GL_RENDERER);
            String version = GLES20.glGetString(GLES20.GL_VERSION);
            String glsl = GLES20.glGetString(GLES20.GL_SHADING_LANGUAGE_VERSION);
            String extensions = GLES20.glGetString(GLES20.GL_EXTENSIONS);
            int[] value = new int[2];
            GLES20.glGetIntegerv(GLES20.GL_SAMPLES, value, 0);
            int samples = value[0];
            value[0] = 0;
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, value, 0);
            int maxTex = value[0];
            int[] range = new int[2];
            int[] prec = new int[1];
            GLES20.glGetShaderPrecisionFormat(
                    GLES20.GL_FRAGMENT_SHADER, GLES20.GL_HIGH_FLOAT, range, 0, prec, 0);
            int shadowSize = shadowTarget != null ? shadowTarget.size : 0;
            Log.i(BearRacerPerf.TAG, BearRacerPerf.formatCapabilities(
                    vendor, renderer, version, glsl, samples, maxTex, prec[0], shadowSize, extensions));
            String[] extChunks = BearRacerPerf.chunkExtensions(extensions, 900);
            for (int i = 0; i < extChunks.length; i++) {
                Log.i(BearRacerPerf.TAG, "ext[" + i + "] " + extChunks[i]);
            }
        } catch (RuntimeException e) {
            Log.w(BearRacerPerf.TAG, "Capability probe failed", e);
        } finally {
            clearGlErrors();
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
        perf.restart();
        Log.i(BearRacerPerf.TAG, "surface " + width + "x" + height);
    }

    @Override public void onDrawFrame(GL10 unused) {
        if (failed || width == 0 || height == 0) return;
        synchronized (pending) { frame.copy(pending); }
        try {
            boolean loaded = frame.level != courseLevel;
            if (loaded) loadCourse(frame.level, frame.distance);
            long now = System.nanoTime();
            float dt = lastNanos == 0 ? 1f / 60 : Math.min(.05f, (now - lastNanos) / 1e9f);
            lastNanos = now;
            streamChunks(frame.distance);
            drawWorld(dt);
            checkGl();
            long end = System.nanoTime();
            if (loaded) {
                perf.reset(now);
            } else {
                perf.frame(now, end, frame.level, frame.phase);
                String report = perf.poll(end);
                if (report != null) Log.i(BearRacerPerf.TAG, report);
            }
        } catch (RuntimeException | OutOfMemoryError e) {
            fail(e);
        }
    }

    private void loadCourse(int level, float startDistance) {
        long startNs = System.nanoTime();
        int gen = courseGen.incrementAndGet();
        readyChunks.clear();
        releaseChunkArrays();
        int count = (int) Math.ceil((BearRacerBoard.goal(level) + 360) / BearRacerCourse.CHUNK);
        chunks = new BearRacerMesh[count];
        chunkLights = new BearRacerMesh[count];
        chunkProps = new BearRacerMesh[count];
        chunkFoliage = new BearRacerMesh[count];
        chunkQueued = new boolean[count];
        courseLevel = level;
        cameraSet = false;
        vfx.reset();

        // Synchronously build only the first 3 visible chunks to keep switch latency << 3s watchdog.
        int first = Math.max(0, Math.min(count - 1, (int) (startDistance - 30) / BearRacerCourse.CHUNK));
        int syncEnd = Math.min(count - 1, first + 2);
        long syncBytes = 0;
        for (int i = first; i <= syncEnd; i++) {
            BearRacerCourse.ChunkData data = BearRacerCourse.buildChunkData(level, i, scenery);
            syncBytes += uploadChunk(i, data);
            chunkQueued[i] = true;
        }
        enqueueStreamRange(level, gen, first, Math.min(count - 1, first + 11));
        long buildMs = Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
        Log.i(BearRacerPerf.TAG, String.format(Locale.US,
                "course level=%d chunks=%d resident=%d vbo=%.2fMiB build=%dms",
                level, count, (syncEnd - first + 1), syncBytes / (1024.0 * 1024.0), buildMs));
    }

    private void streamChunks(float distance) {
        if (chunks == null) return;
        int gen = courseGen.get();
        int first = Math.max(0, (int) (distance - 30) / BearRacerCourse.CHUNK);
        int last = Math.min(chunks.length - 1, (int) (distance + 330) / BearRacerCourse.CHUNK);
        int keepMin = Math.max(0, first - 2);
        int keepMax = Math.min(chunks.length - 1, last + 2);

        // Evict far chunks to maintain bounded ~12-chunk streaming ring memory.
        for (int i = 0; i < chunks.length; i++) {
            if (i < keepMin || i > keepMax) {
                if (chunks[i] != null) {
                    releaseSlot(i);
                    chunkQueued[i] = false;
                }
            }
        }
        // Guarantee immediate chunk under the player is always ready (e.g. after teleport/restore).
        int immediateEnd = Math.min(chunks.length - 1, first + 1);
        for (int i = first; i <= immediateEnd; i++) {
            if (chunks[i] == null) {
                uploadChunk(i, BearRacerCourse.buildChunkData(courseLevel, i, scenery));
                chunkQueued[i] = true;
            }
        }
        // Drain at most 1 background-built chunk per frame to avoid GL upload stalls.
        ReadyChunk readyItem;
        while ((readyItem = readyChunks.poll()) != null) {
            if (readyItem.gen != gen) continue;
            if (readyItem.index >= keepMin && readyItem.index <= keepMax && chunks[readyItem.index] == null) {
                uploadChunk(readyItem.index, readyItem.data);
                break;
            }
        }
        enqueueStreamRange(courseLevel, gen, first, keepMax);
    }

    private void enqueueStreamRange(final int level, final int gen, int from, int to) {
        if (chunkExecutor == null) return;
        final BearRacerScenery sc = scenery;
        for (int i = from; i <= to; i++) {
            if (chunks[i] == null && !chunkQueued[i]) {
                chunkQueued[i] = true;
                final int idx = i;
                chunkExecutor.execute(() -> {
                    if (courseGen.get() != gen) return;
                    BearRacerCourse.ChunkData data = BearRacerCourse.buildChunkData(level, idx, sc);
                    if (courseGen.get() == gen) {
                        readyChunks.offer(new ReadyChunk(gen, idx, data));
                    }
                });
            }
        }
    }

    private long uploadChunk(int i, BearRacerCourse.ChunkData data) {
        long bytes = 0;
        chunks[i] = new BearRacerMesh(data.terrain, BearRacerMesh.FLOATS);
        bytes += chunks[i].bytes();
        if (data.lights != null) {
            chunkLights[i] = new BearRacerMesh(data.lights, BearRacerMesh.FLOATS);
            bytes += chunkLights[i].bytes();
        }
        if (data.props != null) {
            chunkProps[i] = new BearRacerMesh(data.props, BearRacerMesh.FLOATS_UV);
            bytes += chunkProps[i].bytes();
        }
        if (data.foliage != null) {
            chunkFoliage[i] = new BearRacerMesh(data.foliage, BearRacerMesh.FLOATS_UV);
            bytes += chunkFoliage[i].bytes();
        }
        return bytes;
    }

    private void releaseSlot(int i) {
        if (chunks[i] != null) { chunks[i].release(); chunks[i] = null; }
        if (chunkLights[i] != null) { chunkLights[i].release(); chunkLights[i] = null; }
        if (chunkProps[i] != null) { chunkProps[i].release(); chunkProps[i] = null; }
        if (chunkFoliage[i] != null) { chunkFoliage[i].release(); chunkFoliage[i] = null; }
    }

    private void releaseChunkArrays() {
        if (chunks != null) {
            for (int i = 0; i < chunks.length; i++) releaseSlot(i);
        }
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

        // Update authoritative-event-driven 3D VFX pool
        vfx.update(dt, lvl, frame.phase, carX, carY, carZ, frame.speed, frame.steer,
                frame.boost, frame.offroad, frame.energy, frame.wind,
                frame.honey, frame.crashes, frame.checkpoints, perf.fullDensity());

        float[] sunVec = SUN_DIR[lvl];
        updateLight(lvl, distance, sunVec);
        boolean useShadows = shadowTarget != null && perf.shadowsEnabled();
        if (useShadows) {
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
        GLES20.glUniform3f(originUniform, origX, 0, origZ);
        GLES20.glUniform1f(originZUniform, origZ);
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
        GLES20.glUniform1f(heightFogBaseUniform, HEIGHT_FOG_BASE[lvl]);
        GLES20.glUniform1f(heightFogRateUniform, HEIGHT_FOG_RATE[lvl]);
        GLES20.glUniform1f(a2cUniform, msaaSamples >= 2 ? 1f : 0f);
        GLES20.glUniform1f(simpleUniform, perf.simpleShading() ? 1f : 0f);

        bindTextureUnit(0, detailTexture, textureUniform);
        bindTextureUnit(1, useShadows ? shadowTarget.texture : detailTexture, shadowUniform);
        GLES20.glUniform1f(shadowEnabledUniform, useShadows ? 1 - tunnelLight : 0);
        GLES20.glUniform1f(shadowTexelUniform, useShadows ? 1f / shadowTarget.size : 0);
        bindTextureUnit(2, normalTexture, microNormalUniform);
        bindTextureUnit(3, albedoAtlasTexture, albedoAtlasUniform);
        bindTextureUnit(4, foliageRgbTexture, foliageRgbUniform);
        bindTextureUnit(5, foliageAlphaTexture, foliageAlphaUniform);
        bindTextureUnit(6, skylineReflTexture, skylineReflUniform);

        drawScene(false, distance, carX, carY, carZ);
        drawSky(lvl, skyR, skyG, skyB, fogR, fogG, fogB, sunVec, eyeX, cameraY, eyeZ);

        // Selective low-res Bloom pass composited additively onto native 4K MSAA framebuffer.
        if (bloomTarget != null && perf.bloomEnabled()) {
            drawBloom(lvl, distance, carX, carY, carZ);
        }

        anchor[0] = carX; anchor[1] = carY; anchor[2] = carZ; anchor[3] = 1;
        Matrix.multiplyMV(projected, 0, vp, 0, anchor, 0);
        if (projected[3] > .01f) {
            playerScreenX = (projected[0] / projected[3] + 1) * 960;
            playerScreenY = (1 - projected[1] / projected[3]) * 540;
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
    }

    private static void bindTextureUnit(int unit, int texId, int uniformLoc) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId);
        if (uniformLoc >= 0) GLES20.glUniform1i(uniformLoc, unit);
    }

    private void drawBloom(int lvl, float distance, float carX, float carY, float carZ) {
        // 1. Render selective linear emissive + opaque depth occlusion to 960x540 FBO
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomTarget.sceneFb);
        GLES20.glViewport(0, 0, BearRacerMaterials.Bloom.SCENE_W, BearRacerMaterials.Bloom.SCENE_H);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glUseProgram(bloomProgram);
        GLES20.glUniformMatrix4fv(bloomVpUniform, 1, false, vp, 0);
        GLES20.glUniform1f(bloomNightUniform, lvl == 3 ? 1f : 0f);
        GLES20.glUniform1f(bloomBrakeUniform, frame.brake ? 1f : 0f);
        bindTextureUnit(3, albedoAtlasTexture, bloomAtlasUniform);

        GLES20.glEnableVertexAttribArray(bloomPos);
        if (bloomNorm >= 0) GLES20.glEnableVertexAttribArray(bloomNorm);
        GLES20.glEnableVertexAttribArray(bloomCol);
        GLES20.glEnableVertexAttribArray(bloomSurf);
        Matrix.setIdentityM(model, 0);
        GLES20.glUniformMatrix4fv(bloomModelUniform, 1, false, model, 0);
        int first = Math.max(0, (int) (distance - 20) / BearRacerCourse.CHUNK);
        int last = Math.min(chunks.length - 1, (int) (distance + 210) / BearRacerCourse.CHUNK);
        for (int i = first; i <= last; i++) {
            drawBloomMesh(chunks[i]);
            drawBloomMesh(chunkProps[i]);
        }
        // Car (emissive taillights/headlights)
        GLES20.glUniformMatrix4fv(bloomModelUniform, 1, false, carModel, 0);
        drawBloomMesh(racer);

        // Additive emissive layers (streetlamp pools, boost flames, 3D VFX)
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE);
        GLES20.glDepthMask(false);
        Matrix.setIdentityM(model, 0);
        GLES20.glUniformMatrix4fv(bloomModelUniform, 1, false, model, 0);
        if (chunkLights != null) {
            for (int i = first; i <= last; i++) drawBloomMesh(chunkLights[i]);
        }
        vfx.draw(bloomPos, bloomNorm, bloomCol, bloomSurf, bloomUv);
        if (frame.boost && flame != null && wheel != null) {
            float pulse = .85f + .35f * (float) Math.sin(frame.time * 48);
            for (int side = -1; side <= 1; side += 2) {
                System.arraycopy(carModel, 0, model, 0, 16);
                Matrix.translateM(model, 0, side * .43f, .39f, -1.60f);
                Matrix.scaleM(model, 0, 1, 1, pulse);
                GLES20.glUniformMatrix4fv(bloomModelUniform, 1, false, model, 0);
                drawBloomMesh(flame);
            }
        }
        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glDisableVertexAttribArray(bloomPos);
        if (bloomNorm >= 0) GLES20.glDisableVertexAttribArray(bloomNorm);
        GLES20.glDisableVertexAttribArray(bloomCol);
        GLES20.glDisableVertexAttribArray(bloomSurf);
        if (bloomUv >= 0) GLES20.glDisableVertexAttribArray(bloomUv);

        // 2. Separable 9-tap Gaussian blur (960x540 -> ping 480x270 H -> pong 480x270 V)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glUseProgram(blurProgram);
        GLES20.glEnableVertexAttribArray(blurPos);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, skyMesh.bufferId());
        GLES20.glVertexAttribPointer(blurPos, 3, GLES20.GL_FLOAT, false, skyMesh.stride(), 0);

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomTarget.pingFb);
        GLES20.glViewport(0, 0, BearRacerMaterials.Bloom.BLUR_W, BearRacerMaterials.Bloom.BLUR_H);
        bindTextureUnit(0, bloomTarget.sceneTex, blurTexUniform);
        GLES20.glUniform2f(blurStepUniform, 1.5f / BearRacerMaterials.Bloom.BLUR_W, 0f);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6);

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, bloomTarget.pongFb);
        bindTextureUnit(0, bloomTarget.pingTex, blurTexUniform);
        GLES20.glUniform2f(blurStepUniform, 0f, 1.5f / BearRacerMaterials.Bloom.BLUR_H);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6);
        GLES20.glDisableVertexAttribArray(blurPos);

        // 3. Additive soft-rolloff composite onto native 4K MSAA window buffer
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glViewport(0, 0, width, height);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE);
        GLES20.glDepthMask(false);
        GLES20.glUseProgram(compProgram);
        bindTextureUnit(0, bloomTarget.pongTex, compTexUniform);
        float strength = BLOOM_STRENGTH[lvl] + tunnelLight * 0.18f;
        GLES20.glUniform1f(compStrengthUniform, strength);
        GLES20.glEnableVertexAttribArray(compPos);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, skyMesh.bufferId());
        GLES20.glVertexAttribPointer(compPos, 3, GLES20.GL_FLOAT, false, skyMesh.stride(), 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6);
        GLES20.glDisableVertexAttribArray(compPos);
        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
    }

    private void drawBloomMesh(BearRacerMesh mesh) {
        if (mesh == null) return;
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh.bufferId());
        int st = mesh.stride();
        GLES20.glVertexAttribPointer(bloomPos, 3, GLES20.GL_FLOAT, false, st, 0);
        if (bloomNorm >= 0) GLES20.glVertexAttribPointer(bloomNorm, 3, GLES20.GL_FLOAT, false, st, 12);
        GLES20.glVertexAttribPointer(bloomCol, 4, GLES20.GL_FLOAT, false, st, 24);
        GLES20.glVertexAttribPointer(bloomSurf, 4, GLES20.GL_FLOAT, false, st, 40);
        if (bloomUv >= 0) {
            if (mesh.hasUv) {
                GLES20.glEnableVertexAttribArray(bloomUv);
                GLES20.glVertexAttribPointer(bloomUv, 2, GLES20.GL_FLOAT, false, st, 56);
            } else {
                GLES20.glDisableVertexAttribArray(bloomUv);
                GLES20.glVertexAttrib2f(bloomUv, -1f, -1f);
            }
        }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mesh.vertexCount());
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
        GLES20.glVertexAttribPointer(skyPosition, 3, GLES20.GL_FLOAT, false, skyMesh.stride(), 0);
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

        // 1. Opaque terrain + opaque Blender BRM3 props (both cast shadows; Early-Z friendly)
        for (int i = first; i <= last; i++) {
            drawMesh(chunks[i]);
            if (chunkProps != null) drawMesh(chunkProps[i]);
        }

        // 2. Cutout foliage pass (A2C when MSAA >= 2, discard fallback otherwise; skipped in shadow pass)
        if (!depth && chunkFoliage != null) {
            boolean useA2c = msaaSamples >= 2;
            if (useA2c) GLES20.glEnable(GLES20.GL_SAMPLE_ALPHA_TO_COVERAGE);
            int step = perf.fullDensity() ? 1 : 2;
            for (int i = first; i <= last; i += step) {
                drawMesh(chunkFoliage[i]);
            }
            if (useA2c) GLES20.glDisable(GLES20.GL_SAMPLE_ALPHA_TO_COVERAGE);
        }

        // 3. Additive Bund streetlamp ground pools
        if (!depth && chunkLights != null) {
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE);
            GLES20.glDepthMask(false);
            for (int i = first; i <= last; i++) {
                drawMesh(chunkLights[i]);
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
        System.arraycopy(model, 0, carModel, 0, 16);
        setModel();
        drawMesh(racer);
        if (wheel != null) {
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
        // 4. Additive 3D world-space pooled VFX (tire dust, boost ribbons, bursts, crosswind)
        if (!depth) {
            GLES20.glUniform1f(localUniform, 0);
            Matrix.setIdentityM(model, 0);
            setModel();
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE);
            GLES20.glDepthMask(false);
            vfx.draw(position, normal, color, surface, uvAttr);
            GLES20.glDepthMask(true);
            GLES20.glDisable(GLES20.GL_BLEND);
        }

        GLES20.glDisableVertexAttribArray(depth ? shadowPosition : position);
        if (!depth) {
            GLES20.glDisableVertexAttribArray(normal);
            GLES20.glDisableVertexAttribArray(color);
            GLES20.glDisableVertexAttribArray(surface);
            if (uvAttr >= 0) GLES20.glDisableVertexAttribArray(uvAttr);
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
        if (depthPass) {
            GLES20.glUniformMatrix4fv(shadowModelUniform, 1, false, model, 0);
            return;
        }
        GLES20.glUniformMatrix4fv(modelUniform, 1, false, model, 0);
        if (Matrix.invertM(inverseModel, 0, model, 0)) {
            normalMatrix[0] = inverseModel[0]; normalMatrix[1] = inverseModel[4]; normalMatrix[2] = inverseModel[8];
            normalMatrix[3] = inverseModel[1]; normalMatrix[4] = inverseModel[5]; normalMatrix[5] = inverseModel[9];
            normalMatrix[6] = inverseModel[2]; normalMatrix[7] = inverseModel[6]; normalMatrix[8] = inverseModel[10];
        } else {
            normalMatrix[0] = 1; normalMatrix[1] = 0; normalMatrix[2] = 0;
            normalMatrix[3] = 0; normalMatrix[4] = 1; normalMatrix[5] = 0;
            normalMatrix[6] = 0; normalMatrix[7] = 0; normalMatrix[8] = 1;
        }
        GLES20.glUniformMatrix3fv(normalUniform, 1, false, normalMatrix, 0);
    }

    private void drawMesh(BearRacerMesh mesh) {
        if (mesh == null) return;
        if (depthPass) mesh.drawDepth(shadowPosition);
        else mesh.draw(position, normal, color, surface, uvAttr);
    }

    private void object(BearRacerMesh mesh, float x, float y, float z,
            float yaw, float sx, float sy, float sz) {
        Matrix.setIdentityM(model, 0);
        Matrix.translateM(model, 0, x, y, z);
        Matrix.rotateM(model, 0, yaw, 0, 1, 0);
        Matrix.scaleM(model, 0, sx, sy, sz);
        setModel();
        drawMesh(mesh);
    }

    private void createObjects() {
        for (int type = 0; type < 4; type++) {
            BearRacerMesh.Builder b = new BearRacerMesh.Builder();
            float half = BearRacerBoard.obstacleHalfWidth(type);
            b.surface(type == 0 ? BearRacerMesh.STONE : type == 3 ? BearRacerMesh.WOOD : BearRacerMesh.PAINT,
                    type == 0 ? .94f : type == 3 ? .84f : .44f, type == 2 ? .2f : 0, 2);
            if (type == 0) {
                b.ellipsoid(0, .54f, 0, half * .72f, .70f, .86f, 0xff9f9a8c, 18, 9);
                b.ellipsoid(-half * .46f, .34f, .24f, half * .50f, .48f, .58f, 0xff89867a, 14, 7);
                b.ellipsoid(half * .44f, .30f, -.22f, half * .44f, .42f, .52f, 0xffaaa697, 14, 7);
                b.ellipsoid(half * .10f, .88f, -.14f, half * .36f, .32f, .40f, 0xffb8b4a4, 12, 6);
            } else if (type == 1) {
                b.surface(BearRacerMesh.RUBBER, .82f, 0, 2);
                b.boxAO(0, 0, 0, half * 1.48f, .10f, half * 1.48f, 0xff282b30, 0xff3b3f46);
                b.surface(BearRacerMesh.PAINT, .42f, 0, 2);
                b.frustumSmooth(0, .10f, 0, half * .68f, half * .46f, .46f, 0xffd14f20, 0xffe9652f, 20);
                b.frustumSmooth(0, .56f, 0, half * .46f, half * .34f, .24f, 0xfff2f4f7, 0xffffffff, 20);
                b.frustumSmooth(0, .80f, 0, half * .34f, half * .22f, .28f, 0xffe9652f, 0xfff5763a, 20);
                b.frustumSmooth(0, 1.08f, 0, half * .22f, half * .14f, .16f, 0xfff2f4f7, 0xffffffff, 20);
                b.frustumSmooth(0, 1.24f, 0, half * .14f, half * .06f, .18f, 0xffeb6b34, 0xfff87f44, 16);
            } else if (type == 2) {
                b.surface(BearRacerMesh.METAL, .36f, .70f, 2);
                for (int side : new int[]{-1, 1}) {
                    b.boxAO(side * (half - .14f), 0, 0, .16f, 1.24f, .22f, 0xff404850, 0xff626c75);
                    b.box(side * (half - .14f), 0, 0, .28f, .10f, .70f, 0xff464f57);
                }
                b.surface(BearRacerMesh.PAINT, .42f, 0, 2);
                b.boxAO(0, .70f, 0, half * 2, .48f, .22f, 0xffd19718, 0xfff2c037);
                b.box(0, .74f, -.12f, half * 1.9f, .34f, .02f, 0xff282b2e);
                for (int s = -2; s <= 2; s++) {
                    b.box(s * (half * .36f), .74f, -.135f, half * .18f, .34f, .02f, 0xfff6c743);
                }
                b.surface(BearRacerMesh.PAINT, .20f, 0, 2);
                for (int side : new int[]{-1, 1}) {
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
    private static void clearGlErrors() {
        for (int i = 0; i < 16 && GLES20.glGetError() != GLES20.GL_NO_ERROR; i++) { }
    }
    void fail(Throwable error) {
        failed = true;
        ready = false;
        Log.e(TAG, "Realtime renderer failed; restoring Canvas renderer", error);
    }

    private static final class Frame {
        static final int CAPACITY = 256;
        int level, phase, obstacleCount, pickupCount;
        int honey, crashes, checkpoints;
        float distance, x, speed, steer, time, crash, energy, wind;
        boolean boost, brake, offroad;
        final float[] obstacleZ = new float[CAPACITY], obstacleLane = new float[CAPACITY];
        final int[] obstacleType = new int[CAPACITY];
        final boolean[] obstacleGone = new boolean[CAPACITY];
        final float[] pickupZ = new float[CAPACITY], pickupLane = new float[CAPACITY];
        final boolean[] pickupGone = new boolean[CAPACITY];

        void copy(Frame other) {
            level = other.level; phase = other.phase; distance = other.distance; x = other.x;
            speed = other.speed; steer = other.steer; time = other.time; crash = other.crash;
            boost = other.boost; brake = other.brake; offroad = other.offroad;
            honey = other.honey; crashes = other.crashes; checkpoints = other.checkpoints;
            energy = other.energy; wind = other.wind;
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
