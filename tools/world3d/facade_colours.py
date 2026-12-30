# Real wall colours, city by city, for TOWN in src/worker.js: 360 photos (Panoramax, Etalab 2.0 only) crossed with IGN's buildings.
# python facade_colours.py <out folder> [city...]   needs numpy and Pillow. Run it once, for a new city: one small search each,
# as Panoramax asks (https://api.panoramax.xyz/llms.txt). The photos are not kept, but for one a city with the walls read tinted.
import sys,json,math,io,urllib.request as U,numpy as np
from concurrent.futures import ThreadPoolExecutor as TP
from PIL import Image
C={'strasbourg':(48.583,7.750),'lyon':(45.764,4.8357),'bordeaux':(44.838,-.575),'lille':(50.632,3.058),'nice':(43.700,7.272),'toulouse':(43.604,1.444),'paris':(48.866,2.360),'rennes':(48.111,-1.680),'nantes':(47.216,-1.556),'marseille':(43.296,5.376),'montpellier':(43.610,3.876),'grenoble':(45.189,5.726),'dijon':(47.322,5.041),'tours':(47.394,.687)}
K=sys.argv[2:] or list(C)
OUT=sys.argv[1]
def get(u,t=25):
    return U.urlopen(U.Request(u,headers={'User-Agent':'street-colour-test/1.0'}),timeout=t).read()
def city(n):
    la,lo=C[n];e=.0045;kx=111320*math.cos(math.radians(la));log=[n]
    try:
        f=json.loads(get(f'https://api.panoramax.xyz/api/search?bbox={lo-e},{la-e},{lo+e},{la+e}&limit=1000'))['features']
        f=[q for q in f if q['properties'].get('license')=='etalab-2.0' and q['properties'].get('view:azimuth') is not None and (q['properties'].get('exif') or {}).get('Xmp.GPano.ProjectionType')=='equirectangular']
        pick=[]
        for q in f:
            x,y=q['geometry']['coordinates'][:2]
            if all(math.hypot((x-a)*kx,(y-b)*111320)>45 for a,b,_ in pick): pick.append((x,y,q))
            if len(pick)==16: break
        log.append(f'{len(f)} usable, {len(pick)} kept')
        d=.0012;B=json.loads(get('https://data.geopf.fr/wfs/ows?SERVICE=WFS&VERSION=2.0.0&REQUEST=GetFeature&TYPENAMES=BDTOPO_V3:batiment&SRSNAME=EPSG:4326&OUTPUTFORMAT=application/json&COUNT=5000&BBOX=%f,%f,%f,%f,EPSG:4326'%(lo-e-d,la-e-d,lo+e+d,la+e+d)))['features']
        seg=[]
        for i,b in enumerate(B):
            h=b['properties'].get('hauteur') or 0
            g=b['geometry']
            if h<5 or not g: continue
            for poly in (g['coordinates'] if g['type']=='MultiPolygon' else [g['coordinates']]):
                r=np.array(poly[0])[:,:2];r=(r-[lo,la])*[kx,111320]
                for a,c in zip(r[:-1],r[1:]): seg.append((*a,*c,h,i))
        log.append(f'{len(B)} buildings');S=np.array(seg)
        def one(p):
            x,y,q=p;a=q['assets'];im=np.asarray(Image.open(io.BytesIO(get((a.get('sd') or a['hd'])['href']))).convert('RGB')).astype(float)/255
            H,W,_=im.shape;P=np.array([(x-lo)*kx,(y-la)*111320]);A,E2=S[:,:2]-P,S[:,2:4]-S[:,:2];mask=np.zeros((H,W),bool);res={}
            for k in range(0,720):
                t=math.radians(k/2);D=np.array([math.sin(t),math.cos(t)]);den=D[0]*E2[:,1]-D[1]*E2[:,0]
                with np.errstate(all='ignore'): r=(A[:,0]*E2[:,1]-A[:,1]*E2[:,0])/den;s=(A[:,0]*D[1]-A[:,1]*D[0])/den
                ok=(r>0)&(s>=0)&(s<=1)
                if not ok.any(): continue
                j=np.where(ok,r,1e9).argmin();R=r[j]
                if not 4<R<28: continue
                X=int(((k/2-q['properties']['view:azimuth'])/360+.5)*W)%W
                y0,y1=[int((.5-math.atan2(z-2.3,R)/math.pi)*H) for z in (max(4.5,S[j,4]-1.5),4.5)]
                if y1-y0<6: continue
                mask[y0:y1,X]=1;res.setdefault(int(S[j,5]),[]).append(im[y0:y1,X])
            L=[]
            road=im[int(H*.62):int(H*.72)].reshape(-1,3);g=np.median(road,0)
            for i,v in res.items():
                v=np.concatenate(v)
                if len(v)<400: continue
                mx,mn=v.max(1),v.min(1);keep=(v[:,1]<=v[:,0]*1.02)&(v[:,2]<=v[:,0]*1.02)&(mx>.2)&(mn<.93) # leaves, sky and glass out
                if keep.mean()<.45 or keep.sum()<300: continue
                w=v[keep];lum=w.mean(1);w=w[lum>np.quantile(lum,.5)];L.append((i,len(v),*np.median(w,0),*g))
            return L,im,mask
        with TP(5) as t: R=[r for r in t.map(lambda p:_try(one,p),pick) if r]
        rows=[l for r in R for l in r[0]]
        for r in R[:1]:
            im=r[1].copy();im[r[2]]=im[r[2]]*.5+np.array([1,0,.6])*.5;Image.fromarray((im*255).astype('uint8')).resize((1000,500)).save(f'{OUT}/{n}-mask.jpg')
        rows=[r for r in rows if all(map(math.isfinite,r))];json.dump(rows,open(f'{OUT}/{n}.json','w'));v=np.array(rows)
        log.append(f'{len(rows)} facades')
        if len(rows)>=20:
            c=np.array(rows)[:,2:5];c=c/c.max(1,keepdims=True);c=c[(c[:,1]<.995)|(c[:,2]>.9)];c=c[c[:,1]>=c[:,2]-.02] # leaves in front, the camera's cast
            c=c[(c[:,0]/c[:,2]).argsort()];log.append('TOWN '+str([[round(float(x),2) for x in np.median(g,0)[1:]] for g in np.array_split(c,6)]))
        if len(v):
            c=v[:,2:5];o=c[c.sum(1).argsort()];log.append(' '.join('#%02x%02x%02x'%tuple((o[int(q*(len(o)-1))]*255).astype(int)) for q in (.1,.3,.5,.7,.9)));log.append('r/b '+' '.join('%.2f'%x for x in np.quantile(c[:,0]/c[:,2],(.1,.5,.9)))+' road r/b %.2f'%np.median(v[:,5]/v[:,7]))
    except Exception as ex: log.append('ERR '+repr(ex)[:200])
    print(' | '.join(log),flush=True)
def _try(f,p):
    try: return f(p)
    except Exception as ex: print('  photo',repr(ex)[:120]);return None
with TP(4) as t: list(t.map(city,K))
