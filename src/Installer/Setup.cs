using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Management;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Web.Script.Serialization;
using System.Windows.Forms;
using Json = System.Collections.Generic.Dictionary<string,object>;

// Windows / .NET Framework 4.8. The EXE contains the original mod and visual assets. The base game and dependencies stay local.
internal sealed partial class Installer
{
    internal const string Id="Littoral-World-3.0-26.4.1-Fabric";
    internal const string DefaultBase="26.4.1-Fabric 0.20.1";
    internal static readonly string[] Profiles={"performance","balanced","high"};
    const string Shade="Littoral-World-3.0.zip", Owner=".lw-owner.json", CheckList=".lw-files.json";
    const string GameHash="32a48281531d930e37901a7dda4bfa945f4ad92cbd3bd00308bfcc63a52809a1";
    const string LoaderHash="d0c5a082e07410aaff9de7ab196aa6b4236002870f9ba3ad5c1260fcce5110ad";
    static readonly Dictionary<string,string> LocalJars=new Dictionary<string,string>{
        {"fabric-api","649df19056da119fea75615b92ec2d33998c3cec23c519c0c7c7feb1a30b9af1"},
        {"iris","86b1bc1c18d1ea41d2a752a35ec1f1b4bf2fc0f5c957fda5895ba1fcc247f51d"},
        {"sodium","bc0ba7ee823b83b141064d7cc6a6c4ad1c364675ca9004d0bfa39dcb3e1004ce"}
    };
    static readonly UTF8Encoding Utf8=new UTF8Encoding(false,true);
    static readonly string[] Mutable={"options.txt","config/iris.properties","config/littoral-world.properties","config/littoral-physics.properties","config/littoral-flow.properties","shaderpacks/"+Shade+".txt"};
    readonly JavaScriptSerializer json=new JavaScriptSerializer{MaxJsonLength=32000000,RecursionLimit=150};
    readonly string root,versions,target,baseName;
    readonly Action<string> say;
    readonly Dictionary<string,string> copy=new Dictionary<string,string>();
    Dictionary<string,string> manifest;
    ZipArchive pack;
    Json source;
    string stamp { get {return DateTime.Now.ToString("yyyyMMdd-HHmmss")+"-"+Guid.NewGuid().ToString("N").Substring(0,6);} }
    public Installer(string path,string instance,Action<string> log){
        root=Path.GetFullPath(path);
        versions=Path.Combine(root,"versions");
        target=Path.Combine(versions,Id);
        Guard(!String.IsNullOrWhiteSpace(instance) && instance==Path.GetFileName(instance) &&
            instance.IndexOfAny(Path.GetInvalidFileNameChars())<0 && instance.Trim(' ','.')==instance &&
            !String.Equals(instance,Id,StringComparison.OrdinalIgnoreCase),"基础版本名称无效。");
        baseName=instance;say=log;
    }
    static void Guard(bool test,string message){if(!test)throw new InvalidOperationException(message);}
    static string Digest(Stream s){
        using(var sha=SHA256.Create())return BitConverter.ToString(sha.ComputeHash(s)).Replace("-","").ToLowerInvariant();
    }
    static string Hash(string path){using(var f=File.OpenRead(path))return Digest(f);}
    static string Read(string file){return File.ReadAllText(file,Utf8);}
    static string Entry(ZipArchive z,string name){
        var e=z.GetEntry(name);
        Guard(e!=null && e.Length<16000000,"缺少有效的 "+name);
        using(var r=new StreamReader(e.Open(),Utf8))return r.ReadToEnd();
    }
    static void Plain(string path){
        if(Directory.Exists(path)||File.Exists(path))
            Guard((File.GetAttributes(path)&FileAttributes.ReparsePoint)==0,"请勿将安装目录或受管文件重定向到其他位置。"+path);
    }
    static string Child(string parent,string relative){
        var segments=relative.Split('/');
        string here=parent;
        Plain(parent);
        foreach(var part in segments){
            Guard(part.Length!=0 && part.TrimEnd(' ','.')==part && part.IndexOfAny(Path.GetInvalidFileNameChars())<0,"文件名无效 "+relative);
            here=Path.Combine(here,part);Plain(here);
        }
        return here;
    }
    static void Create(string file,string data){
        Directory.CreateDirectory(Path.GetDirectoryName(file));
        using(var t=new StreamWriter(new FileStream(file,FileMode.CreateNew,FileAccess.Write,FileShare.None),Utf8))t.Write(data);
    }
    static void JarEntry(ZipArchive jar,string name,byte[] data){
        var e=jar.CreateEntry(name,CompressionLevel.Optimal);
        e.LastWriteTime=new DateTimeOffset(2000,1,1,0,0,0,TimeSpan.Zero);
        using(var s=e.Open())s.Write(data,0,data.Length);
    }
    static void Match(string file,string expected){
        Guard(File.Exists(file),"缺少文件 "+file);
        Guard(Hash(file)==expected,"文件版本或校验值不匹配，未覆盖原文件。"+file);
    }
    // This distribution targets the full, merged local 26.4.1/Fabric manifest.
    // Ignore just formatting, version label and timestamps. This rules out inherited
    // user paths, forced quick play and additional launch-time mods or JVM switches.
    const string LaunchHash="8a2a7c0159e720fc961357d70d2774d38e53e18272ab9d3b8fc5ed0d09f85307";
    string Canonical(object item){
        var obj=item as Json;
        if(obj!=null)return "{"+String.Join(",",obj.Keys.OrderBy(k=>k,StringComparer.Ordinal)
            .Select(k=>json.Serialize(k)+":"+Canonical(obj[k])))+"}";
        var array=item as System.Collections.IEnumerable;
        if(array!=null && !(item is string))return "["+String.Join(",",array.Cast<object>().Select(Canonical))+"]";
        return json.Serialize(item);
    }
    void SafeLaunch(Json settings){
        var check=new Json(settings);
        foreach(string label in new[]{"id","time","releaseTime"})check.Remove(label);
        using(var input=new MemoryStream(Utf8.GetBytes(Canonical(check))))
            Guard(Digest(input)==LaunchHash,"启动清单与支持的完整 Fabric 基础版本不同。请使用未经修改的合并清单，不要加继承、外部模组或固定目录参数。");
    }
    void Source(){
        var basis=Path.Combine(versions,baseName);
        Guard(Directory.Exists(basis),"未找到基础实例。请选择已有 26.4.1 Fabric 实例所在的 .minecraft 目录，并核对版本文件夹名。");
        source=json.Deserialize<Json>(Read(Path.Combine(basis,baseName+".json")));
        Guard((string)source["id"]==baseName && (string)source["clientVersion"]=="26.4.1" && (string)source["mainClass"]=="net.fabricmc.loader.impl.launch.knot.KnotClient" &&
            Convert.ToInt32(((Json)source["javaVersion"])["majorVersion"])==25 && (string)source["assets"]=="36","需要完整的 Minecraft 26.4.1 Fabric 版本清单。");
        var libs=((System.Collections.IEnumerable)source["libraries"]).Cast<Json>().Select(x=>(string)x["name"]).ToList();
        Guard(libs.Count(n=>n.StartsWith("net.fabricmc:fabric-loader:"))==1 && libs.Contains("net.fabricmc:fabric-loader:0.20.1"),"需要 Fabric Loader 0.20.1。");
        Match(Path.Combine(root,@"libraries\net\fabricmc\fabric-loader\0.20.1\fabric-loader-0.20.1.jar"),LoaderHash);
        SafeLaunch(source);
        string game=Path.Combine(basis,baseName+".jar");
        Match(game,GameHash);
        copy.Add(Id+".jar",game);
        var bundled=Path.Combine(root,@"runtime\java-runtime-epsilon");
        var choices=new[]{bundled,Environment.GetEnvironmentVariable("LW_JAVA_HOME"),Environment.GetEnvironmentVariable("JAVA_HOME")};
        string runtime=choices.Where(x=>!String.IsNullOrEmpty(x)).FirstOrDefault(x=>
            File.Exists(Path.Combine(x,@"bin\javaw.exe")) && File.Exists(Path.Combine(x,"release")) &&
            Regex.IsMatch(Read(Path.Combine(x,"release")),"(?m)^JAVA_VERSION=\"25(?:\\.|\"|\\+)"));
        Guard(runtime!=null,"未找到 Java 25。请在启动器安装 java-runtime-epsilon，或把 LW_JAVA_HOME 指向本机 Java 25。");
        Guard(File.Exists(Path.Combine(root,@"assets\indexes\36.json")),"缺少资源索引 36，请先正常启动一次基础版本。");
        foreach(var dep in LocalJars){
            var files=Directory.GetFiles(Path.Combine(basis,"mods"),"*.jar").Where(f=>Hash(f)==dep.Value).ToArray();
            Guard(files.Length==1,"基础实例必须包含一份匹配版本的 "+dep.Key+"。请核对说明中的版本与 SHA-256。");
            copy.Add("mods/"+dep.Key+".jar",files[0]);
        }
        say("基础实例、游戏、Loader 和三项本地依赖通过核对。");
        say("请在启动器中使用 "+runtime);
    }
    void Payload(){
        manifest=json.Deserialize<Dictionary<string,string>>(Entry(pack,"manifest.json"));
        Guard(pack.Entries.Count==manifest.Count+1,"载荷数量异常。");
        var unique=new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach(var item in pack.Entries){
            string path=item.FullName;
            Guard(unique.Add(path),"重复条目 "+path);
            if(path=="manifest.json")continue;
            Guard(manifest.ContainsKey(path) && item.Length<512000000,"未登记的条目 "+path);
            using(var data=item.Open())Guard(Digest(data)==manifest[path],"内置载荷校验失败 "+path);
        }
        Guard(manifest.ContainsKey("world-core.bin") && manifest.ContainsKey("root/shaderpacks/"+Shade),"整合内容不完整。");
    }
    void Extract(string prefix,string dir){
        foreach(var e in pack.Entries.Where(x=>x.FullName.StartsWith(prefix,StringComparison.Ordinal))){
            var f=Child(dir,e.FullName.Substring(prefix.Length));
            Directory.CreateDirectory(Path.GetDirectoryName(f));
            using(var dst=new FileStream(f,FileMode.CreateNew,FileAccess.Write,FileShare.None))
            using(var src=e.Open())src.CopyTo(dst);
            Match(f,manifest[e.FullName]);
        }
    }
    // Regenerate the four local dimension files both at assembly and verification.
    // Do not trust an editable hash file as proof of the installed production classes.
    IEnumerable<KeyValuePair<string,byte[]>> Generated(ZipArchive game){
        foreach(string kind in new[]{"real","wonder"}){
            var preset=json.Deserialize<Json>(Entry(game,"data/minecraft/worldgen/world_preset/normal.json"));
            var settings=json.Deserialize<Json>(Entry(game,"data/minecraft/worldgen/noise_settings/overworld.json"));
            var ow=(Json)((Json)preset["dimensions"])["minecraft:overworld"];
            ((Json)ow["generator"])["settings"]="terra_relief:"+kind;
            var router=(Json)settings["noise_router"];
            var relief=new Json{{"type","terra_relief:relief"},{"base","minecraft:overworld/final_density"},{"wonder",kind=="wonder"}};
            foreach(var field in new[]{"continents","erosion","temperature","vegetation"})relief.Add(field,router[field]);
            router["final_density"]=relief;
            yield return new KeyValuePair<string,byte[]>("data/terra_relief/worldgen/world_preset/"+kind+".json",Utf8.GetBytes(json.Serialize(preset)));
            yield return new KeyValuePair<string,byte[]>("data/terra_relief/worldgen/noise_settings/"+kind+".json",Utf8.GetBytes(json.Serialize(settings)));
        }
    }
    const string WorldMod="mods/Littoral-World-3.0.0.jar";
    void World(string dir,bool compare){
        using(var game=ZipFile.OpenRead(Child(dir,Id+".jar")))
        using(var temp=new MemoryStream()){
            using(var s=pack.GetEntry("world-core.bin").Open())s.CopyTo(temp);
            temp.Position=0;
            string path=Child(dir,WorldMod);
            using(var core=new ZipArchive(temp,ZipArchiveMode.Read))
            using(var jar=ZipFile.Open(path,compare?ZipArchiveMode.Read:ZipArchiveMode.Create)){
                if(compare)Guard(jar.Entries.Count==core.Entries.Count+4,"整合模组条目数量不符。");
                foreach(var e in core.Entries){
                    using(var buf=new MemoryStream()){
                        using(var s=e.Open())s.CopyTo(buf);
                        WriteOrCompare(jar,e.FullName,buf.ToArray(),compare);
                    }
                }
                foreach(var f in Generated(game))WriteOrCompare(jar,f.Key,f.Value,compare);
            }
        }
    }
    static void WriteOrCompare(ZipArchive jar,string name,byte[] data,bool compare){
        if(!compare){JarEntry(jar,name,data);return;}
        var e=jar.GetEntry(name);
        Guard(e!=null && e.Length==data.Length,"整合模组内容变化 "+name);
        using(var stream=e.Open())
        using(var expected=new MemoryStream(data))Guard(Digest(stream)==Digest(expected),"整合模组校验失败 "+name);
    }
    void CheckOwner(){
        Guard(Directory.Exists(target),"尚未安装 "+Id);
        var tag=Child(target,Owner);
        Guard(File.Exists(tag),"目标名称已被其他实例占用，已停止。");
        var meta=json.Deserialize<Json>(Read(tag));
        Guard((string)meta["product"]==Id && (string)meta["schema"]=="lw30" && (string)meta["folder"]==Id &&
            (string)json.Deserialize<Json>(Read(Child(target,Id+".json")))["id"]==Id,"归属标记不符，已停止。");
    }
    void Idle(){
        // Never kill processes. Also check the real JAR and existing save locks.
        using(var list=new ManagementObjectSearcher("SELECT Name,CommandLine FROM Win32_Process WHERE Name='java.exe' OR Name='javaw.exe'"))
        using(var result=list.Get()){
            foreach(ManagementObject p in result){
                var command=(string)p["CommandLine"]??"";
                Guard(command.IndexOf(Id,StringComparison.OrdinalIgnoreCase)<0,"请自行正常退出 Littoral World 再操作。");
            }
        }
        string saves=Child(target,"saves");
        if(Directory.Exists(saves))foreach(var dir in Directory.GetDirectories(saves)){
            Plain(dir);
            var file=Child(dir,"session.lock");
            if(File.Exists(file))using(var f=File.Open(file,FileMode.Open,FileAccess.ReadWrite,FileShare.None)){f.Lock(0,1);f.Unlock(0,1);}
        }
        var mods=Child(target,"mods");
        if(Directory.Exists(mods))foreach(var file in Directory.GetFiles(mods,"*.jar")){
            Plain(file);
            using(var f=File.Open(file,FileMode.Open,FileAccess.Read,FileShare.None)){}
        }
    }
    IEnumerable<string> Names(){
        return manifest.Keys.Where(k=>k.StartsWith("root/")).Select(k=>k.Substring(5)).Concat(new[]{Id+".jar",Id+".json","mods/fabric-api.jar","mods/iris.jar","mods/sodium.jar","mods/Littoral-World-3.0.0.jar"});
    }
    Dictionary<string,string> Core(string dir){
        return Names().ToDictionary(x=>x,x=>Hash(Child(dir,x)));
    }
    void Verify(string dir){
        string isolation=Child(dir,"PCL/Setup.ini");
        Guard(File.Exists(isolation),"找不到版本隔离设置，请在 PCL 中启用该版本的独立游戏目录。");
        var keys=File.ReadAllLines(isolation).Where(row=>Regex.IsMatch(row,@"^\s*VersionArgumentIndieV2\s*[:=]",RegexOptions.IgnoreCase)).ToList();
        Guard(keys.Count>0 && keys.All(row=>Regex.IsMatch(row,@"^\s*VersionArgumentIndieV2\s*:\s*true\s*$",RegexOptions.IgnoreCase)),
            "版本隔离未启用或设置冲突。请在 PCL 中核对后再试。");
        var list=json.Deserialize<Dictionary<string,string>>(Read(Child(dir,CheckList)));
        Guard(new HashSet<string>(Names(),StringComparer.Ordinal).SetEquals(list.Keys),"受管文件列表不符。");
        Guard(list[Id+".jar"]==GameHash,"客户端校验记录不符。");
        foreach(var dep in LocalJars)Guard(list["mods/"+dep.Key+".jar"]==dep.Value,"本地依赖记录不符。");
        foreach(var f in manifest.Where(q=>q.Key.StartsWith("root/")))Guard(list[f.Key.Substring(5)]==f.Value,"整合包版本不符。");
        foreach(var f in list)Match(Child(dir,f.Key),f.Value);
        var conf=json.Deserialize<Json>(Read(Child(dir,Id+".json")));
        Guard((string)conf["id"]==Id,"实例版本标识不符。");
        SafeLaunch(conf);
        World(dir,true);
        var extra=Directory.GetFiles(Child(dir,"mods"),"*.jar").Select(f=>"mods/"+Path.GetFileName(f)).Where(f=>!list.ContainsKey(f)).ToList();
        Guard(extra.Count==0,"实例中有额外模组，请先手动核对兼容性。"+String.Join(", ",extra));
        foreach(var k in Mutable)Guard(File.Exists(Child(dir,k)),"缺少配置 "+k);
        say("已核对 "+list.Count+" 个核心文件。存档及可编辑设置不做内容覆盖。");
    }
}

