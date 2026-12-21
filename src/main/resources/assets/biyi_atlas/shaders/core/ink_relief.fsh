#version 150

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform vec3 Sun;
uniform vec3 Weather; // rain, thunder, cyclic world time
uniform vec4 MapSpace; // projected origin, blocks/texel, texels/block
// selected zone, revealing zone (0 = whole map), progress, lighting present
uniform vec4 Region;
uniform vec4 Bounds;
uniform vec4 Grade;
uniform float Strength;
in vec2 mapUV;
out vec4 fragColor;

float zone(vec2 p,vec2 size){
    return round(texelFetch(Sampler0,ivec2(clamp(p,vec2(0.),size-1.)),0).a*255.);
}
float hash(vec2 p){
    vec3 c=fract(p.xyx*vec3(.1031,.1030,.0973));
    c+=dot(c,c.yzx+33.33);
    return fract((c.x+c.y)*c.z);
}

// Fixed mineral pattern. Only its heat changes, so the fissures do not slide over the map.
float basalt(vec2 p){
    vec2 i=floor(p),f=fract(p);
    f=f*f*(3.-2.*f);
    return mix(mix(hash(i),hash(i+vec2(1.,0.)),f.x),
               mix(hash(i+vec2(0.,1.)),hash(i+1.),f.x),f.y);
}

void main() {
    // At high zoom keep one screen pixel of filtering around each texel boundary.
    vec2 size = vec2(textureSize(Sampler0, 0));
    vec2 grid = mapUV * size;
    vec2 footprint = clamp(fwidth(grid), vec2(0.08), vec2(1.0));
    vec2 uv = (floor(grid) + 0.5 + clamp((fract(grid) - 0.5) / footprint, -0.5, 0.5)) / size;
    vec2 texel=max(vec2(.52),fwidth(grid)*1.6);
    float id=zone(grid,size);
    if(id==0.)discard;
    float spark=0.;
    if(Region.y>=0. && (Region.y==0.||Region.y==id) && Region.z<1.){
        // Reveal only the target's winning faces. Each wedge rises independently.
        vec2 local=(grid-Bounds.xy)/Bounds.zw-.5;
        vec2 cell=local*Bounds.zw/max(2.,max(Bounds.z,Bounds.w)/22.);
        cell=vec2(cell.x+.29*cell.y,cell.y*1.14);
        vec2 pos=fract(cell),key=floor(cell);
        float d1=8.,d2=8.,seed=0.;
        for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
            vec2 k=vec2(x,y);
            float rand=hash(key+k);
            vec2 v=k+.06+.88*vec2(rand,hash(key+k+19.7))-pos;
            float dist=dot(v,v);
            if(dist<d1){d2=d1;d1=dist;seed=rand;}
            else d2=min(d2,dist);
        }
        float edge=sqrt(d2)-sqrt(d1);
        float delay=.64*min(1.,length(local)*1.4142)+.135*seed;
        float t=smoothstep(delay,delay+.22,Region.z);
        if(t<=.003 || edge<.73*(1.-t))discard;
        vec2 lifted=grid-vec2((seed-.5)*.032,.10+.06*seed)*Bounds.zw*(1.-t);
        if(t<1. && zone(lifted,size)==id)uv=mix(uv,lifted/size,smoothstep(.0,.12,1.-t));
        spark=(1.-t)*(.22+1.15*(1.-smoothstep(0.,.10,edge-.73*(1.-t))));
    }
    vec4 base=texture(Sampler0,uv);
    // Never interpolate material flags between a river and its bank.
    vec4 light = Region.w>0. ? texture(Sampler1, uv) : vec4(1.,0.,0.,0.);
    float code=Region.w>0. ? round(texelFetch(Sampler1,ivec2(clamp(uv*size,vec2(0.),size-1.)),0).r*255.) : 240.;
    light.r=floor(code/16.)/15.;
    float material=mod(code,4.);
    float climate=mod(floor(code/4.),4.);
    vec2 p=MapSpace.xy+uv*size*MapSpace.z;
    float detail=smoothstep(.55,3.,min(MapSpace.w,1./max(.001,max(texel.x,texel.y)*MapSpace.z*.625)));
    float rain=climate==3.?0.:Weather.x*smoothstep(.42,1.,light.r);
    float cloud=clamp(.65*Weather.x+.35*Weather.y,0.,1.);
    float t=Weather.z;
    float horizon = mix(light.a, light.b, smoothstep(-0.1, 0.1, Sun.x));
    float shadow = smoothstep(Sun.y - 0.055, Sun.y + 0.055, horizon)
                 * smoothstep(0.0, 0.10, horizon)*(1.-.8*cloud);
    float sky = light.r * (1.0 - 0.68 * shadow);
    float lamp = light.g * (0.24 + 0.76 * light.g);
    float dusk = (1.0 - smoothstep(0.05, 0.50, Sun.y)) * (1.0 - shadow);
    vec3 day = base.rgb * (0.55 + 0.45 * max(sky, light.g));
    day *= mix(vec3(1.0), vec3(1.06, 0.94, 0.82), dusk);
    float foliage = smoothstep(0.0, 0.12, base.g - max(base.b, base.r));
    vec3 moon = vec3(0.18, 0.235, 0.39 - 0.17 * foliage) * (0.32 + 0.68 * light.r);
    vec3 night = base.rgb * (moon + vec3(1.18, 0.91, 0.57) * lamp)
               + vec3(0.14, 0.075, 0.027) * lamp;
    vec3 colour=mix(day,night,Sun.z);
    // Sky darkening already includes the world weather. Diffuse direct light under clouds.
    colour*=mix(vec3(1.),vec3(.86,.93,1.04),cloud*(1.-lamp));
    if(material==1.){
        // Calm water: keep measured bathymetry legible without a repeating surface pattern.
        colour*=mix(vec3(1.),vec3(.86,.94,1.03),rain);
        colour+=vec3(.018,.025,.031)*sky*(1.-Sun.z)*(1.-cloud);
    }else if(material==2.){
        float crust=basalt(p*.53)*.74+basalt(p*1.27)*.26;
        float heat=.5+.5*sin(t*4.+crust*12.);
        float veins=1.-smoothstep(.008,.075,abs(crust-.49));
        vec3 hot=base.rgb*vec3(1.07,.94+.11*heat,.74);
        hot+=vec3(.15,.37,.085)*veins*detail*(.72+.28*heat);
        colour=max(colour*.72,hot);
    }else if(material==3.){
        // Broad groups break up repeated leaf tiles while preserving the sampled canopy profile.
        float patchTone=sin(.58*p.x+.41*p.y)*cos(.32*p.x-.61*p.y);
        colour*=1.+.105*patchTone;
        colour*=mix(vec3(1.),vec3(.78,.91,.91),rain);
        colour+=vec3(.048,.073,.049)*sky*detail*max(0.,patchTone)*(1.-Sun.z);
    }
    if(rain>0. && detail>0. && material!=2. && material!=1.){
        bool snow=climate==2.;
        vec2 cell=p*(snow?vec2(.47):vec2(.58,.26));
        float seed=hash(floor(cell));
        float age=fract(seed+t*(snow?9.:29.)/6.2831853);
        vec2 drop=fract(cell)-vec2(.2+.6*fract(seed*31.)+.08*sin(t*5.+seed),age);
        drop.x+=.18*drop.y;
        float streak=1.-smoothstep(.025,.105,length(drop*vec2(1.,snow?1.:.24)));
        colour+=vec3(.76,.89,1.)*streak*rain*detail*age*(1.-age)*(snow?1.8:.48)*(1.-.65*Sun.z);
    }
    // Grade lit terrain only. Fade the contrast pivot with daylight to retain lamp detail.
    if (Strength > 0.) {
        float pivot = mix(.45,.095,Sun.z);
        vec3 c = colour * exp2(Grade.x);
        c = max(vec3(0.),c + (c - pivot) * Grade.y);
        float luma = dot(c,vec3(.2126,.7152,.0722));
        c += (c - vec3(luma)) * Grade.z;
        c *= vec3(1.+.21*Grade.w,1.+.025*Grade.w,1.-.24*Grade.w);
        colour = mix(colour,clamp(c,0.,1.),Strength);
    }

    vec4 sides=vec4(zone(grid+vec2(texel.x,0.),size),zone(grid-vec2(texel.x,0.),size),
                    zone(grid+vec2(0.,texel.y),size),zone(grid-vec2(0.,texel.y),size));
    bool outer=any(equal(sides,vec4(0.)));
    bool focus=Region.x==id || Region.x==0.;
    if(Region.x==id)colour=mix(colour,vec3(1.,.78,.35),.092);
    if(outer)colour=mix(colour,vec3(1.,.83,.52),focus?.98:.68);
    else if(id!=255. && any(notEqual(sides,vec4(id)))){
        colour=mix(colour,focus?vec3(1.,.86,.52):vec3(.55,.88,.82),focus?.98:.66);
    }
    colour+=spark*vec3(1.,.61,.19);
    fragColor=vec4(colour,1.);

}
