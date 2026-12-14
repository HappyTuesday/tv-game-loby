package tv.gamelobby.android;

/** Deterministic world chunks. Uploaded once per course, never rebuilt per frame. */
final class BearRacerCourse {
    static final int CHUNK = 40;
    static final int[] SKY = {0xff75adc3, 0xff62b2cf, 0xff89b7c7, 0xff253d5f};
    static final int[] FOG = {0xffdbd3b8, 0xffb3d5d8, 0xffb4c9c4, 0xff52617b};
    private static final int[] GROUND = {0xffc7a875, 0xffc3c39b, 0xff506c57, 0xff49535b};
    private static final int[] ASPHALT = {0xff42474b, 0xff424c51, 0xff596066, 0xff363e49};

    static float height(float z) {
        return .6f * (float) Math.sin(z * .008f);
    }

    static float center(int level, float z) {
        return BearRacerBoard.roadOffset(level, z);
    }

    static BearRacerMesh build(int level, int index) {
        BearRacerMesh.Builder mesh = new BearRacerMesh.Builder();
        float start = index * CHUNK;
        for (float z = start; z < start + CHUNK; z += 4f) {
            float next = z + 4f;
            float a = center(level, z), b = center(level, next);
            float y = height(z), y2 = height(next);
            BearRacerBoard.Zone zone = BearRacerBoard.zoneAt(level, z);
            boolean bridge = zone == BearRacerBoard.Zone.BRIDGE;
            float ground = bridge ? -23f : -.12f;
            mesh.surface(BearRacerMesh.GROUND,.96f,0,.25f);
            strip(mesh, a, y+ground, z, b, y2+ground, next, -340, 340, GROUND[level]);
            if (level == 1 || bridge) {
                mesh.surface(BearRacerMesh.WATER,.20f,.25f,.125f);
                strip(mesh, a,y+(bridge?-22.8f:-.08f),z,
                        b,y2+(bridge?-22.8f:-.08f),next,
                        bridge?-340:13,340,level==1?0xff398f9d:0xff367e77);
            }
            if (level == 3) {
                mesh.surface(BearRacerMesh.WATER,.24f,.25f,.125f);
                // Keep river above the ground strip, continuous across chunks.
                strip(mesh,a,y-.08f,z,b,y2-.08f,next,-100,-12,0xff3b6475);
            }
            mesh.surface(BearRacerMesh.STONE,.88f,0,.5f);
            strip(mesh,a,y-.045f,z,b,y2-.045f,next,-8,8,
                    bridge?0xff83908c:level==0?0xffc1ab80:0xffa0a59c);
            mesh.surface(BearRacerMesh.ROAD,.89f,0,2);
            strip(mesh,a,y,z,b,y2,next,-6,6,ASPHALT[level]);
            mesh.surface(BearRacerMesh.PAINT,.66f,0,2);
            strip(mesh,a,y+.012f,z,b,y2+.012f,next,-5.9f,-5.76f,0xffe9e6cb);
            strip(mesh,a,y+.012f,z,b,y2+.012f,next,5.76f,5.9f,0xffe9e6cb);
            if (((int)z / 4) % 3 != 2) {
                for (int side : new int[]{-1, 1}) {
                    strip(mesh,a,y+.014f,z,b,y2+.014f,next,
                            side*2f-.055f,side*2f+.055f,0xffecebd7);
                }
            }
            if (bridge || level == 1 || level == 3) {
                mesh.surface(BearRacerMesh.METAL,.38f,.65f,2);
                for (int side : new int[]{-1, 1}) {
                    float x = side * 6.7f;
                    mesh.beam(a+x,y+.78f,z,b+x,y2+.78f,next,.07f,0xff9baeb1);
                    mesh.beam(a+x,y+.40f,z,b+x,y2+.40f,next,.045f,0xff798c91);
                    mesh.box(a+x,y,z,.12f,1.0f,.12f,0xffb8c7c3);
                    if (bridge) {
                        int cycle = (int) ((z - 300) / 220f);
                        float towerZ = 300 + cycle * 220 + 110;
                        float relative = (z - towerZ) / 110f;
                        float relative2 = (next - towerZ) / 110f;
                        float cable = 5.5f + 17 * (1-Math.abs(relative)) * (1-Math.abs(relative));
                        float cable2 = 5.5f + 17 * (1-Math.abs(relative2)) * (1-Math.abs(relative2));
                        mesh.beam(a+x,y+cable,z,b+x,y2+cable2,next,.09f,0xffd9ded7);
                        mesh.beam(a+x,y+1,z,a+x,y+cable,z,.025f,0xffc4d2d1);
                    }
                }
            }
            if (zone == BearRacerBoard.Zone.TUNNEL) tunnel(mesh,a,y,z,b,y2,next);
            if (((int)z) % 12 == 0 && zone != BearRacerBoard.Zone.TUNNEL) {
                float side = (((int)z / 12) & 1) == 0 ? -1 : 1;
                float x = a + side * (9 + noise((int)z, 9) * 4);
                if (level == 0) cactus(mesh,x,y,z,1.1f+noise((int)z,2));
                if (level == 1 && side < 0) palm(mesh,x,y,z);
                if (level == 2 && !bridge) tree(mesh,x,y,z);
                if (level == 3) lamp(mesh,a+side*8,y,z);
            }
        }
        scenery(mesh,level,start,index);
        return mesh.upload();
    }

    private static void strip(BearRacerMesh.Builder m,float a,float y,float z,
            float b,float y2,float next,float left,float right,int color) {
        m.quad(a+left,y,z,a+left+(b-a),y2,next,b+right,y2,next,a+right,y,z,color,0);
    }

    private static void tunnel(BearRacerMesh.Builder m,float a,float y,float z,
            float b,float y2,float next) {
        m.surface(BearRacerMesh.STONE,.87f,0,.25f);
        for (int i=0;i<24;i++) {
            double t=i*Math.PI/24, t2=(i+1)*Math.PI/24;
            float x=(float)Math.cos(t)*7.3f, top=(float)Math.sin(t)*7.7f+.1f;
            float x2=(float)Math.cos(t2)*7.3f, top2=(float)Math.sin(t2)*7.7f+.1f;
            m.quad(a+x,y+top,z,b+x,y2+top,next,b+x2,y2+top2,next,
                    a+x2,y+top2,z,i%6==0?0xff686f73:0xff545e65,0);
        }
        m.surface(BearRacerMesh.METAL,.42f,.35f,1);
        if (((int)z)%12==0) {
            // Recessed ribs and continuous guide rails give the tunnel depth.
            for(int i=0;i<16;i++) {
                double t=i*Math.PI/16,t2=(i+1)*Math.PI/16;
                m.beam(a+(float)Math.cos(t)*7.24f,y+(float)Math.sin(t)*7.64f+.1f,z,
                        a+(float)Math.cos(t2)*7.24f,y+(float)Math.sin(t2)*7.64f+.1f,z,
                        .045f,0xffa4a9a4);
            }
            for (int side:new int[]{-1,1}) {
                float x=a+side*5.5f;
                m.quad(x-.12f,y+5.1f,z-.7f,x+.12f,y+5.1f,z-.7f,
                        x+.12f,y+5.1f,z+.7f,x-.12f,y+5.1f,z+.7f,0xffffe3a2,1);
                m.box(a+side*6.95f,y+.2f,z,.14f,.38f,.3f,0xffedbb53);
            }
        }
    }

    private static void scenery(BearRacerMesh.Builder m,int level,float z,int index) {
        float x=center(level,z), y=height(z);
        for (int side:new int[]{-1,1}) {
            float n=noise(index,side+4);
            if (level==0) {
                m.surface(BearRacerMesh.GROUND,.98f,0,.125f);
                m.ellipsoid(x+side*(48+n*28),y-5,z+20,35+n*25,9+n*14,30,
                        index%2==0?0xffc6a172:0xffb4916c,20,10);
                m.surface(BearRacerMesh.STONE,.96f,0,.125f);
                m.cone(x+side*145,y-6,z+16,65,22+n*24,0xffa99f8e,6);
            } else if (level==1) {
                if (side<0) {
                    m.surface(BearRacerMesh.GROUND,.96f,0,.125f);
                    m.ellipsoid(x-66,y-8,z+18,40,18+n*22,34,0xff64846e,20,10);
                    tree(m,x-18,y,z+10);
                } else {
                    m.surface(BearRacerMesh.PAINT,.22f,.2f,.5f);
                    // Pale strips on the water give a stable, receding wave pattern.
                    m.box(x+27+n*25,y-.035f,z+7,12,.015f,.15f,0xffa9d8d0);
                    if (index%3==0) {
                        m.box(x+65,y+.1f,z+16,1.8f,.6f,4.3f,0xffeee8d1);
                        m.triangle(x+65,y+1,z+16,x+65,y+7,z+16,
                                x+68,y+1,z+16,0xfff3ecda,0);
                    }
                }
            } else if (level==2) {
                m.surface(BearRacerMesh.STONE,.95f,0,.25f);
                m.ellipsoid(x+side*(63+n*25),-24,z+20,40+n*20,38+n*28,36,
                        index%2==0?0xff607a6b:0xff779180,16,8);
                float towerZ=410+Math.round((z-410)/220f)*220f;
                if (towerZ>=300 && towerZ<1450 && towerZ>=z && towerZ<z+CHUNK) {
                    m.surface(BearRacerMesh.STONE,.76f,0,.5f);
                    float cx=center(level,towerZ), h=height(towerZ);
                    m.box(cx+side*7,h-15,towerZ,1.4f,38,2.1f,0xffb8c5c1);
                    if (side==1) m.box(cx,h+21,towerZ,15,1.4f,2.1f,0xffc5d0cb);
                }
            } else if (side<0) {
                // River, embankment and skyline across the water.
                building(m,x-115,y-1,z+10,7+n*8,15+n*42,13,0xff5d7189);
                if (index%9==2) {
                    m.surface(BearRacerMesh.METAL,.38f,.52f,.5f);
                    m.box(x-89,y,z+12,1.6f,42,1.6f,0xff9ca4ba);
                    m.ellipsoid(x-89,y+17,z+12,6,5.7f,6,0xffb96f86,24,12);
                    m.ellipsoid(x-89,y+35,z+12,3.6f,3.5f,3.6f,0xffd189a0,20,10);
                    m.cone(x-89,y+42,z+12,.8f,9,0xffc6c9d4,12);
                    for(int leg=-1;leg<=1;leg++) {
                        double angle=leg*Math.PI*2/3;
                        m.beam(x-89+(float)Math.cos(angle)*6,y,z+12+(float)Math.sin(angle)*6,
                                x-89,y+16,z+12,.38f,0xffb0b4c1);
                    }
                }
            } else {
                building(m,x+18+n*7,y,z+18,9,7+n*10,18,
                        index%2==0?0xffb5a38e:0xff8d929b);
                for(int i=0;i<4;i++) m.box(x+11,y,z+i*7,1.0f,4.5f,.65f,0xffd0c2aa);
            }
        }
    }

    private static void building(BearRacerMesh.Builder m,float x,float y,float z,
            float w,float h,float d,int color) {
        m.surface(BearRacerMesh.STONE,.84f,0,.25f);
        m.box(x,y,z,w,h,d,color);
        m.box(x,y+h,z,w+1,.32f,d+1,0xffc4c3b6);
        for(float floor=3;floor<h;floor+=6) {
            m.box(x,y+floor,z,w+.20f,.14f,d+.20f,0xffc5bdac);
        }
        m.surface(BearRacerMesh.PAINT,.22f,.2f,1);
        for (float floor=2;floor<h-1;floor+=3) {
            for (float dz=-d/2+1.5f;dz<d/2;dz+=3) {
                float side=x<0?1:-1;
                float wx=x+side*(w/2+.015f);
                m.quad(wx,y+floor,z+dz-.4f,wx,y+floor+1,z+dz-.4f,
                        wx,y+floor+1,z+dz+.4f,wx,y+floor,z+dz+.4f,0xffe9cb8c,.8f);
            }
        }
    }

    private static void cactus(BearRacerMesh.Builder m,float x,float y,float z,float s) {
        m.surface(BearRacerMesh.FUR,.88f,0,2);
        m.ellipsoid(x,y+1.3f*s,z,.22f*s,1.4f*s,.22f*s,0xff487b5a,12,8);
        for(int side:new int[]{-1,1}) {
            m.ellipsoid(x+side*.42f*s,y+1.2f*s,z,.44f*s,.17f*s,.17f*s,
                    0xff518661,12,6);
            m.ellipsoid(x+side*.70f*s,y+1.65f*s,z,.17f*s,.64f*s,.17f*s,
                    0xff518661,12,8);
        }
    }

    private static void palm(BearRacerMesh.Builder m,float x,float y,float z) {
        m.surface(BearRacerMesh.WOOD,.94f,0,1);
        for(int j=0;j<4;j++) m.frustum(x+j*.15f,y+j*1.5f,z,
                .23f-j*.025f,.205f-j*.025f,1.5f,0xff937858,8);
        m.surface(BearRacerMesh.FUR,.83f,0,1);
        for(int i=0;i<7;i++) {
            double a=i*Math.PI*2/7;
            float dx=(float)Math.cos(a),dz=(float)Math.sin(a);
            for(int j=0;j<3;j++) {
                float t=j/3f,u=(j+1)/3f,w=.44f*(1-t),w2=.44f*(1-u)+.025f;
                float h=y+6.2f+.9f*t-2.5f*t*t,h2=y+6.2f+.9f*u-2.5f*u*u;
                m.quad(x+.6f+dx*t*3.8f-dz*w,h,z+dz*t*3.8f+dx*w,
                        x+.6f+dx*u*3.8f-dz*w2,h2,z+dz*u*3.8f+dx*w2,
                        x+.6f+dx*u*3.8f+dz*w2,h2,z+dz*u*3.8f-dx*w2,
                        x+.6f+dx*t*3.8f+dz*w,h,z+dz*t*3.8f-dx*w,0xff528568,0);
            }
        }
    }

    private static void tree(BearRacerMesh.Builder m,float x,float y,float z) {
        m.surface(BearRacerMesh.WOOD,.96f,0,1);
        m.box(x,y,z,.35f,2,.35f,0xff826e53);
        m.surface(BearRacerMesh.FUR,.93f,0,1);
        m.ellipsoid(x,y+3.7f,z,1.9f,2.9f,1.7f,0xff3e735c,12,8);
        m.ellipsoid(x-.7f,y+3.1f,z-.4f,1.3f,1.7f,1.3f,0xff56876b,12,8);
    }

    private static void lamp(BearRacerMesh.Builder m,float x,float y,float z) {
        m.surface(BearRacerMesh.METAL,.34f,.7f,2);
        float side=x-center(3,z)>0?-1:1;
        m.box(x,y,z,.13f,6,.13f,0xff899b9e);
        m.beam(x,y+6,z,x+side*1.5f,y+6.1f,z,.08f,0xff899b9e);
        m.quad(x+side*1.5f-.35f,y+6,z-.18f,x+side*1.5f+.35f,y+6,z-.18f,
                x+side*1.5f+.35f,y+6,z+.18f,x+side*1.5f-.35f,y+6,z+.18f,
                0xffffd888,1);
    }

    private static float noise(int index,int salt) {
        int n=index*374761393+salt*668265263;
        n=(n^(n>>>13))*1274126177;
        return ((n^(n>>>16))&65535)/65535f;
    }
}
