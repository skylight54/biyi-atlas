package com.biyi.atlas.map;

/** A ground/canopy pair and the light measured immediately above each surface. */
public final class ReliefScene {
    public static final int UNKNOWN=-1, OPEN_SKY=0xf0;
    private ReliefScene(){}

    public static int pack(int groundLight,int topLight,int rise,int depth,int kind){
        return (groundLight^OPEN_SKY)|((topLight^groundLight)<<8)|
                (Math.min(255,rise)<<16)|(Math.min(15,depth)<<24)|(kind<<28);
    }
    public static int groundLight(int scene){return scene==UNKNOWN?OPEN_SKY:(scene&255)^OPEN_SKY;}
    public static int topLight(int scene){return scene==UNKNOWN?OPEN_SKY:groundLight(scene)^((scene>>>8)&255);}
    public static int rise(int scene){return scene==UNKNOWN?0:(scene>>>16)&255;}
    /** Leaf thickness if rise > 0, otherwise flowing depth or the substrate for snow. */
    public static int depth(int scene){return scene==UNKNOWN?0:(scene>>>24)&15;}
    // A split crown needs runs in addition to the compact top layer.
    private static final int LAYERED=1<<31, TRUNK=1<<30;
    static int withLayers(int scene){return scene|LAYERED;}
    static boolean layered(int scene){return scene!=UNKNOWN&&(scene&LAYERED)!=0;}
    public static boolean trunk(int scene){return scene!=UNKNOWN&&(scene&TRUNK)!=0;}
    public static int withTrunk(int scene){return scene|TRUNK;}
    public static int foliage(int scene){return (scene>>>28)&3;}
}
