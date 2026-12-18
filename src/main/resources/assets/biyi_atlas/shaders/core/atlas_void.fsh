#version 150
uniform vec4 Plane;
uniform float Phase;
in vec2 mapUV;
out vec4 fragColor;

float hash(vec2 p) {
    vec3 q=fract(p.xyx*vec3(.1031,.1030,.0973));
    q+=dot(q,q.yzx+33.33);
    return fract((q.x+q.y)*q.z);
}

void main(){
    vec2 p=(mapUV-.5)*Plane.xy+Plane.zw;
    // Fractured ink plates. The two nearest seeds define each seam.
    vec2 lattice=vec2(p.x+.24*p.y,p.y*1.32)/44.;
    vec2 base=floor(lattice),pos=fract(lattice);
    float nearD=10.,farD=10.,h=0.;
    vec2 center=vec2(0.);
    for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
        vec2 k=vec2(x,y);
        vec2 key=base+k;
        float rand=hash(key);
        vec2 offset=k+.05+.9*vec2(rand,hash(key+19.7))-pos;
        float dist=dot(offset,offset);
        if(dist<nearD){
            farD=nearD;nearD=dist;center=offset;h=rand;
        }else farD=min(farD,dist);
    }
    float d=sqrt(farD)-sqrt(nearD);
    float gap=.012+.16*h*h*h;
    float prism=smoothstep(gap,gap+.038,d);
    float rim=smoothstep(gap-.022,gap,d)*(1.-smoothstep(gap,gap+.024,d));
    float haze=.45+.28*sin(p.x*.012+p.y*.02)+.24*cos(p.x*.007-p.y*.018);
    vec3 ink=mix(vec3(.014,.025,.065),vec3(.04,.111,.135),haze*(1.-length(mapUV-.5)));
    float fade=.24+.76*smoothstep(.0,.88,haze);
    ink+=prism*vec3(.038,.089,.104)*(.22+h)*(.62+center.y*.55)*fade;
    ink+=rim*vec3(.105,.265,.29)*h*h*fade;
    ink+=.06*vec3(.17,.54,.67)*exp(-14.*d)*fade;
    // Small detached fragments and glints drift at a different depth.
    vec2 q=(p-Plane.zw*.46)/23.;
    float seed=hash(floor(q));
    vec2 v=fract(q)-.5;
    float pulse=sin(Phase*4.+seed*53.);
    v.y+=.11*pulse;
    v.x+=.57*(hash(floor(q)+7.)-.5);
    v.y+=.46*(hash(floor(q)-13.)-.5);
    v.x+=v.y*(seed-.92)*15.;
    float dist=max(abs(v.x)*1.45+v.y*.6,-v.y*.66);
    float gleam=(1.-smoothstep(.008,.033,length(v)))*step(.61,seed);
    float shard=(1.-smoothstep(.021,.043,dist-.035*pulse))*step(.89,seed);
    ink+=(gleam*.64+shard*.46)*mix(vec3(.32,.76,.79),vec3(1.,.77,.41),step(.96,seed))*(.75+.24*pulse);
    fragColor=vec4(ink,1.);
}
