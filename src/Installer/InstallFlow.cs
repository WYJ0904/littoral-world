using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Reflection;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;
using Json = System.Collections.Generic.Dictionary<string,object>;

internal sealed partial class Installer
{
    // A switch updates only managed keys, preserving controls, unrelated resource packs and user preferences.
    string Merge(string original,string sep,Dictionary<string,string> changes){
        var result=new List<string>();
        var keys=new HashSet<string>(changes.Keys);
        foreach(string line in original.Replace("\r","").Split('\n')){
            int i=line.IndexOf(sep,StringComparison.Ordinal);
            string key=i>0?line.Substring(0,i).Trim():"";
            if(!changes.ContainsKey(key)){
                if(line.Length>0)result.Add(line);
                continue;
            }
            if(!keys.Remove(key))continue;
            var value=changes[key];
            if(key=="resourcePacks"){
                string[] old=json.Deserialize<string[]>(line.Substring(i+1));
                var keep=new List<string>();
                int slot=-1;
                foreach(var id in old){
                    if(id=="file/Surface-2.5-64x.zip" || id=="file/Surface-2.5-128x.zip")slot=keep.Count;
                    else keep.Add(id);
                }
                keep.Insert(slot<0?keep.Count:slot,json.Deserialize<string[]>(value).Last());
                if(!keep.Contains("vanilla"))keep.Insert(0,"vanilla");
                value=json.Serialize(keep);
            }
            result.Add(key+sep+value);
        }
        foreach(var key in keys.OrderBy(k=>k))result.Add(key+sep+changes[key]);
        return String.Join("\r\n",result)+"\r\n";
    }
    Dictionary<string,string> Settings(string dir,string profile,bool fresh){
        Guard(Profiles.Contains(profile),"无效档位。");
        var values=json.Deserialize<Dictionary<string,Dictionary<string,string>>>(Entry(pack,"profiles/"+profile+".json"));
        var changes=new Dictionary<string,string>();
        foreach(var key in Mutable){
            string file=Child(dir,key);
            if(!fresh && (key=="config/littoral-physics.properties" || key=="config/littoral-flow.properties"))continue;
            var props=values[key];
            string text=File.Exists(file)?Read(file):"";
            if(!fresh && key=="options.txt")props.Remove("simulationDistance");
            if(fresh && key=="options.txt"){
                text="version:5141\nlang:zh_cn\nfullscreen:false\nmaxFps:260\nenableVsync:false\npreferredGraphicsBackend:\"opengl\"\ngraphicsPreset:\"custom\"\nincompatibleResourcePacks:[]\n";
            }
            if(!fresh && key=="config/littoral-world.properties"){
                foreach(var name in new[]{"chance","strength","difficulty","severity","hazard","physics","maxBodies","radius","fluids"})props.Remove(name);
            }
            changes.Add(key,Merge(text,key=="options.txt"?":":"=",props));
        }
        return changes;
    }
    void Profile(string preset){
        CheckOwner();Idle();Verify(target);
        var files=Settings(target,preset,false);
        var backup=Child(target,".lw-backups/"+stamp);
        foreach(var pair in files){
            string old=Child(target,pair.Key);
            var dest=Child(backup,pair.Key);
            Directory.CreateDirectory(Path.GetDirectoryName(dest));
            File.Copy(old,dest,false);
            Match(dest,Hash(old));
        }
        say("原设置已备份到 "+backup);
        var applied=new List<string>();
        try{
            foreach(var pair in files){
                var dest=Child(target,pair.Key);
                var tmp=dest+"."+stamp+".new";
                Create(tmp,pair.Value);
                Match(dest,Hash(Child(backup,pair.Key)));
                File.Replace(tmp,dest,null);
                applied.Add(pair.Key);
                Guard(Read(dest)==pair.Value,"写后校验失败 "+dest);
            }
        }catch{
            foreach(string key in applied){
                var dest=Child(target,key);
                if(File.Exists(dest) && Read(dest)==files[key])File.Copy(Child(backup,key),dest,true);
            }
            throw;
        }
        say("已应用 "+preset+"。请从启动器重新启动独立实例。");
    }
    void Install(string preset){
        Guard(!Directory.Exists(target) && !File.Exists(target),"目标实例已存在。为保护文件，本次安装停止。已装用户可执行校验或切换档位。");
        Source();
        string staging=Child(root,"Littoral-Staging-"+stamp);
        Guard(!Directory.Exists(staging),"暂存目录冲突。");
        Directory.CreateDirectory(staging);
        try{
            Extract("root/",staging);
            foreach(var f in copy){
                var dest=Child(staging,f.Key);
                Directory.CreateDirectory(Path.GetDirectoryName(dest));
                File.Copy(f.Value,dest,false);
                Match(dest,Hash(f.Value));
            }
            Match(Child(staging,Id+".jar"),GameHash);
            foreach(var dep in LocalJars)Match(Child(staging,"mods/"+dep.Key+".jar"),dep.Value);
            source["id"]=Id;
            Create(Child(staging,Id+".json"),json.Serialize(source));
            Create(Child(staging,"PCL/Setup.ini"),"VersionArgumentIndieV2:True\r\n");
            World(staging,false);
            foreach(var f in Settings(staging,preset,true))Create(Child(staging,f.Key),f.Value);
            Directory.CreateDirectory(Child(staging,"saves"));
            Create(Child(staging,Owner),json.Serialize(new Json{{"schema","lw30"},{"product",Id},{"folder",Id},{"source",baseName}}));
            Create(Child(staging,CheckList),json.Serialize(Core(staging)));
            Verify(staging);
            // Publish only after every write and verification succeeds. Never merge with an existing version.
            Directory.Move(staging,target);
        }catch{
            say("尚未发布实例。保留独立暂存目录供核对 "+staging);
            throw;
        }
        say("安装完成 "+target);
        say("刷新 PCL 后选择 "+Id+"。确认启用版本隔离、Java 25 和 6 GiB 堆，在单人游戏中创建新世界。");
    }
    void Uninstall(){
        CheckOwner();Idle();
        var backups=Child(root,"LittoralWorld-Backups");
        Directory.CreateDirectory(backups);
        var to=Child(backups,Id+"-"+stamp);
        Guard(!Directory.Exists(to),"备份目录冲突。");
        Directory.Move(target,to);
        say("已从版本列表移出。存档、设置与完整实例均保留在 "+to);
    }
    internal void Run(string action,string profile){
        Guard(Directory.Exists(versions),"请选择包含 versions 的 .minecraft 根目录。");
        Plain(root);Plain(versions);Plain(target);
        using(var mutex=new Mutex(false,@"Local\LittoralWorldSetup30")){
            bool held=false;
            try{
                try{held=mutex.WaitOne(0);}catch(AbandonedMutexException){held=true;}
                Guard(held,"另一安装器正在操作，稍后再试。");
                if(action=="uninstall"){Uninstall();return;}
                if(action=="check"){Source();return;}
                using(var data=Assembly.GetExecutingAssembly().GetManifestResourceStream("Littoral.zip"))
                using(pack=new ZipArchive(data,ZipArchiveMode.Read)){
                    Payload();
                    switch(action){
                        case "install":Install(profile);break;
                        case "verify":CheckOwner();Verify(target);break;
                        case "profile":Profile(profile);break;
                        default:throw new ArgumentException("可选操作 install / check / verify / profile / uninstall");
                    }
                }
            }finally{if(held)mutex.ReleaseMutex();}
        }
    }
}

