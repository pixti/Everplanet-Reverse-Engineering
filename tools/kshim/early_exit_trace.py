"""Spawn the KShim GameClient under Frida and log the APIs that explain an early exit.
Observation only (no memory patching). Output: analysis/kshim/early-exit-<time>.log
usage: python tools/kshim/early_exit_trace.py [--exe F:\\dev\\EverPlanet_KShim\\GameClient.exe] [--seconds 20]
"""
import argparse, os, sys, time, frida

JS = r"""
function bt(ctx){ try { return Thread.backtrace(ctx, Backtracer.ACCURATE).slice(0,8).map(a=>{const m=Process.findModuleByAddress(a); return m? m.name+'+0x'+a.sub(m.base).toString(16): a.toString();}).join(' < '); } catch(e){ return '?'; } }
function w(p){ try { return p.isNull()? null : p.readUtf16String(); } catch(e){ return '<bad>'; } }
function a(p){ try { return p.isNull()? null : p.readAnsiString(); } catch(e){ return '<bad>'; } }
const H = {
 'kernel32.dll!ExitProcess': (args,ctx)=>['ExitProcess', args[0].toInt32(), bt(ctx)],
 'kernel32.dll!TerminateProcess': (args,ctx)=>['TerminateProcess', args[0], args[1].toInt32(), bt(ctx)],
 'ntdll.dll!NtTerminateProcess': (args,ctx)=>['NtTerminateProcess', args[0], args[1].toInt32(), bt(ctx)],
 'kernel32.dll!CreateMutexW': (args,ctx)=>['CreateMutexW', w(args[2])],
 'kernel32.dll!CreateMutexA': (args,ctx)=>['CreateMutexA', a(args[2])],
 'kernel32.dll!OpenMutexW': (args,ctx)=>['OpenMutexW', w(args[2])],
 'kernel32.dll!CreateFileW': (args,ctx)=>['CreateFileW', w(args[0])],
 'kernel32.dll!CreateFileA': (args,ctx)=>['CreateFileA', a(args[0])],
 'kernel32.dll!LoadLibraryW': (args,ctx)=>['LoadLibraryW', w(args[0])],
 'kernel32.dll!LoadLibraryA': (args,ctx)=>['LoadLibraryA', a(args[0])],
 'kernel32.dll!CreateProcessW': (args,ctx)=>['CreateProcessW', w(args[0]), w(args[1])],
 'kernel32.dll!GetModuleFileNameW': (args,ctx)=>['GetModuleFileNameW', args[0], bt(ctx)],
 'advapi32.dll!RegOpenKeyExW': (args,ctx)=>['RegOpenKeyExW', args[0], w(args[1])],
 'advapi32.dll!RegOpenKeyExA': (args,ctx)=>['RegOpenKeyExA', args[0], a(args[1])],
 'user32.dll!MessageBoxW': (args,ctx)=>['MessageBoxW', w(args[1]), w(args[2])],
 'user32.dll!MessageBoxA': (args,ctx)=>['MessageBoxA', a(args[1]), a(args[2])],
 'wininet.dll!InternetOpenUrlW': (args,ctx)=>['InternetOpenUrlW', w(args[1]), bt(ctx)],
 'wininet.dll!InternetOpenUrlA': (args,ctx)=>['InternetOpenUrlA', a(args[1]), bt(ctx)],
 'wininet.dll!InternetConnectW': (args,ctx)=>['InternetConnectW', w(args[1]), args[2].toInt32(), bt(ctx)],
 'wininet.dll!InternetConnectA': (args,ctx)=>['InternetConnectA', a(args[1]), args[2].toInt32(), bt(ctx)],
 'wininet.dll!HttpOpenRequestW': (args,ctx)=>['HttpOpenRequestW', w(args[1]), w(args[2])],
 'wininet.dll!HttpOpenRequestA': (args,ctx)=>['HttpOpenRequestA', a(args[1]), a(args[2])],
 'urlmon.dll!URLDownloadToCacheFileW': (args,ctx)=>['URLDownloadToCacheFileW', w(args[1]), bt(ctx)],
 'urlmon.dll!URLDownloadToFileW': (args,ctx)=>['URLDownloadToFileW', w(args[1]), bt(ctx)],
 'urlmon.dll!URLOpenBlockingStreamW': (args,ctx)=>['URLOpenBlockingStreamW', w(args[1]), bt(ctx)],
 'shell32.dll!ShellExecuteW': (args,ctx)=>['ShellExecuteW', w(args[1]), w(args[2]), w(args[3])],
 'ws2_32.dll!recv': (args,ctx)=>['recv', args[0].toInt32(), args[2].toInt32(), bt(ctx)],
 'ws2_32.dll!send': (args,ctx)=>['send', args[0].toInt32(), args[2].toInt32(), bt(ctx)],
 'ws2_32.dll!closesocket': (args,ctx)=>['closesocket', args[0].toInt32(), bt(ctx)],
 'ws2_32.dll!shutdown': (args,ctx)=>['shutdown', args[0].toInt32(), bt(ctx)],
 'ws2_32.dll!connect': (args,ctx)=>{ const sa=args[1]; const fam=sa.readU16(); let s='fam='+fam; if(fam==2){ const port=(sa.add(2).readU8()<<8)|sa.add(3).readU8(); const ip=[4,5,6,7].map(i=>sa.add(i).readU8()).join('.'); s=ip+':'+port;} return ['connect', s, bt(ctx)]; },
};
function sa(p){ const fam=p.readU16(); if(fam==2){ const port=(p.add(2).readU8()<<8)|p.add(3).readU8(); return [4,5,6,7].map(i=>p.add(i).readU8()).join('.')+':'+port; } return 'fam='+fam; }
H['ws2_32.dll!WSAConnect'] = (args,ctx)=>['WSAConnect', args[0].toInt32(), sa(args[1]), bt(ctx)];
// return value + WSAGetLastError / GetLastError for connection attempts (proves firewall rejection = 10013 WSAEACCES)
const RET = { 'ws2_32.dll!WSAConnect':'wsa', 'ws2_32.dll!connect':'wsa', 'wininet.dll!InternetOpenUrlW':'win', 'wininet.dll!InternetOpenUrlA':'win' };
let _wsaErr = null, _getLastErr = null;
function lastErr(kind){ try { if(kind==='wsa'){ if(!_wsaErr){ const m=Process.findModuleByName('ws2_32.dll'); _wsaErr=new NativeFunction(m.findExportByName('WSAGetLastError'),'int',[]);} return _wsaErr(); }
  if(!_getLastErr){ const m=Process.findModuleByName('kernel32.dll'); _getLastErr=new NativeFunction(m.findExportByName('GetLastError'),'uint32',[]);} return _getLastErr(); } catch(e){ return '?'; } }
const hooked = new Set();
// NMCO exports: log code / args on enter and return value on leave (observation only)
const NM = ['NMCO_CallNMFunc','NMCO_MemoryFree','NMCO_SetPatchOption','NMCO_SetLocale','NMCO_SetLocaleAndRegion',
            'NMCO_SetUseFriendModuleOption','NMCO_SetUseNGMOption','NMCO_SetVersionFileUrl','NMCO_SetVersionFileUrlA','NMCO_SetVersionFileUrlW'];
const nmHooked = new Set();
function hookNmco(){
 const m = Process.findModuleByName('nmcogame.dll'); if(!m) return;
 for (const fn of NM){ if(nmHooked.has(fn)) continue; const p=m.findExportByName(fn); if(!p) continue; nmHooked.add(fn);
  Interceptor.attach(p,{ onEnter(args){ this.fn=fn; this.a=[args[0],args[1],args[2],args[3]];
     let extra=[]; if(fn==='NMCO_CallNMFunc'){ const inb=args[1]; try{ const len=inb.add(4).readU32(); extra=['code=0x'+args[0].toString(16),'inLen='+len,'in='+hexs(inb.add(8),Math.min(len,96))]; }catch(e){} }
     else extra=[args[0].toString(),args[1].toString()];
     send({t:Date.now(), ev:['NMCO>',fn].concat(extra)}); },
   onLeave(r){ let extra=[]; if(this.fn==='NMCO_CallNMFunc'){ try{ const out=this.a[2].readPointer(); const ol=this.a[3].readU32(); const body=out.add(8); extra=['outLen='+ol,'out='+hexs(body,Math.min(ol,64))]; }catch(e){ extra=['out=?'+e]; } }
     send({t:Date.now(), ev:['NMCO<',this.fn,'ret='+r.toInt32()].concat(extra)}); } });
 }
}
function hexs(p,n){ const b=new Uint8Array(p.readByteArray(n)); return Array.from(b).map(x=>('0'+x.toString(16)).slice(-2)).join(''); }
function tryHook(){
 for (const k in H){ if (hooked.has(k)) continue; const [mod,fn]=k.split('!');
  let p=null; try { const m=Process.findModuleByName(mod); if(m) p=m.findExportByName(fn); } catch(e){}
  if(!p) continue; hooked.add(k);
  const kind = RET[k];
  Interceptor.attach(p,{ onEnter(args){ try { send({t:Date.now(), ev:H[k](args,this.context)}); } catch(e){ send({err:k+' '+e}); } },
    onLeave: kind ? function(r){ send({t:Date.now(), ev:[k.split('!')[1]+'<', 'ret='+r.toInt32(), 'err='+lastErr(kind)]}); } : undefined });
 }
}
tryHook();
Process.attachModuleObserver({ onAdded(m){ send({t:Date.now(), ev:['module', m.name, m.path]}); tryHook(); if(m.name.toLowerCase()==='nmcogame.dll') hookNmco(); } });
"""

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--exe', default=r'F:\dev\EverPlanet_KShim\GameClient.exe')
    ap.add_argument('--args', default='-login -loginserveraddr:127.0.0.1:3392')
    ap.add_argument('--seconds', type=int, default=20)
    a = ap.parse_args()
    out = os.path.join(r'F:\dev\EverPlanet\analysis\kshim', time.strftime('early-exit-%Y%m%d-%H%M%S.log'))
    f = open(out, 'w', encoding='utf-8')
    def log(s):
        line = time.strftime('%H:%M:%S ') + s
        print(line); f.write(line + '\n'); f.flush()
    env = dict(os.environ); env['__COMPAT_LAYER'] = 'RunAsInvoker'
    os.environ['__COMPAT_LAYER'] = 'RunAsInvoker'
    dev = frida.get_local_device()
    pid = dev.spawn([a.exe] + a.args.split(), cwd=os.path.dirname(a.exe), env=env)
    log(f'spawned pid={pid} exe={a.exe} args={a.args}')
    s = dev.attach(pid)
    done = {'v': False}
    s.on('detached', lambda reason, crash: (log(f'detached reason={reason} crash={crash}'), done.__setitem__('v', True)))
    sc = s.create_script(JS)
    sc.on('message', lambda m, d: log(repr(m.get('payload', m))))
    sc.load(); dev.resume(pid)
    end = time.time() + a.seconds
    while time.time() < end and not done['v']: time.sleep(0.2)
    if not done['v']:
        log('still running after timeout -> kill');
        try: dev.kill(pid)
        except Exception as e: log(f'kill failed {e}')
    log(f'log: {out}')

if __name__ == '__main__':
    main()
