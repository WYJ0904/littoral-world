using System;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Text;
using System.Threading.Tasks;
using System.Windows.Forms;

internal sealed class ControlRoom:Form
{
    readonly TextBox home=new TextBox(),basis=new TextBox(),log=new TextBox();
    readonly ComboBox quality=new ComboBox();
    readonly FlowLayoutPanel row=new FlowLayoutPanel();
    readonly Button choose=new Button();
    static readonly Color Ink=Color.FromArgb(21,40,48),Sea=Color.FromArgb(10,98,92);
    bool busy;
    Label Caption(string text,int x,int y,int w,int h,float size,FontStyle style=FontStyle.Regular){
        var l=new Label{Text=text,AutoSize=false,Location=new Point(x,y),Size=new Size(w,h),ForeColor=Ink,Font=new Font("Microsoft YaHei UI",size,style),TextAlign=ContentAlignment.MiddleLeft};
        Controls.Add(l);return l;
    }
    void Add(Control c,int x,int y,int w,int h){c.SetBounds(x,y,w,h);Controls.Add(c);}
    void ActionButton(string text,string verb,int w,bool primary=false){
        var b=new Button{Text=text,Width=w,Height=39,BackColor=primary?Sea:Color.FromArgb(231,239,237),ForeColor=primary?Color.White:Ink,FlatStyle=FlatStyle.Flat,Cursor=Cursors.Hand,Margin=new Padding(0,0,8,0)};
        b.FlatAppearance.BorderSize=0;
        b.Click+=async(s,e)=>await RunAction(verb);row.Controls.Add(b);
    }
    internal ControlRoom(string root){
        Text="Littoral World 3.0  ·  独立实例管理";
        StartPosition=FormStartPosition.CenterScreen;
        FormBorderStyle=FormBorderStyle.FixedSingle;MaximizeBox=false;
        Font=new Font("Microsoft YaHei UI",9.5f);BackColor=Color.White;
        ClientSize=new Size(774,488);AutoScaleMode=AutoScaleMode.Dpi;AutoScaleDimensions=new SizeF(96f,96f);
        Caption("Littoral World  3.0",28,28,352,48,21,FontStyle.Bold);
        var spec=Caption("Java 25    /    Minecraft 26.4.1    /    Fabric 0.20.1",350,38,396,32,9.5f);
        spec.TextAlign=ContentAlignment.MiddleRight;
        Caption("单独安装 3.0，保留原版本和存档。不会自动迁移旧世界。",30,74,717,27,10);
        Caption("游戏根目录",30,116,112,29,9.5f,FontStyle.Bold);
        home.Text=root;Add(home,145,118,519,26);
        choose.Text="浏览";Add(choose,670,115,75,31);
        choose.Click+=(s,e)=>{using(var f=new FolderBrowserDialog{Description="选择包含 versions 的 .minecraft 目录",SelectedPath=home.Text,ShowNewFolderButton=false})if(f.ShowDialog()==DialogResult.OK)home.Text=f.SelectedPath;};
        Caption("基础版本名称",30,153,111,30,9.5f,FontStyle.Bold);
        basis.Text=Installer.DefaultBase;Add(basis,145,155,295,25);
        Caption("画质",464,153,52,30,9.5f,FontStyle.Bold);
        quality.DropDownStyle=ComboBoxStyle.DropDownList;
        quality.Items.AddRange(new object[]{"性能   /   64×","均衡   /   128× 默认","高画质 / 128×"});
        quality.SelectedIndex=1;Add(quality,516,154,229,28);
        Add(row,30,202,737,47);
        ActionButton("安装独立实例","install",151,true);
        ActionButton("检查环境","check",125);
        ActionButton("校验文件","verify",125);
        ActionButton("应用档位","profile",125);
        ActionButton("安全卸载","uninstall",135);
        log.Multiline=true;log.ReadOnly=true;log.ScrollBars=ScrollBars.Vertical;log.BackColor=Color.FromArgb(242,246,246);
        log.ForeColor=Ink;log.BorderStyle=BorderStyle.None;
        Add(log,31,258,714,136);
        log.Text="准备就绪。首次安装请选择画质，然后点击“安装独立实例”。\r\n\r\n安装后在游戏内“选项”中打开 Littoral World。这里也可离线切换配置。切换和卸载前，请保存并正常退出该实例。卸载会将整个实例移入备份目录。";
        Caption("单人游戏  /  创建新的世界     ·     在“选项”中打开 Littoral World 调整设置",30,402,720,30,10,FontStyle.Bold);
        Caption("非 Minecraft 官方产品，与 Mojang 或 Microsoft 无关联，未经两者认可。",30,439,720,23,8.5f);
        FormClosing+=(s,e)=>{if(busy)e.Cancel=true;};
    }
    async Task RunAction(string action){
        if(busy)return;
        if(action=="uninstall" && MessageBox.Show(this,"将 Littoral World 独立实例移出版本列表？\n存档与配置将保留在游戏根目录的 LittoralWorld-Backups 中。","安全卸载",MessageBoxButtons.YesNo,MessageBoxIcon.Question)!=DialogResult.Yes)return;
        if(action=="profile" && MessageBox.Show(this,"将备份并切换画质。保留物理、灾害、键位和存档。是否继续？","应用档位",MessageBoxButtons.YesNo,MessageBoxIcon.Question)!=DialogResult.Yes)return;
        string path=home.Text,version=basis.Text,preset=Installer.Profiles[quality.SelectedIndex];
        busy=true;row.Enabled=choose.Enabled=home.Enabled=basis.Enabled=quality.Enabled=false;
        log.Text="正在处理，请稍候…\r\n";
        try{
            await Task.Run(()=>new Installer(path,version,line=>BeginInvoke(new Action(()=>log.AppendText(line+"\r\n")))).Run(action,preset));
            log.AppendText("操作完成。\r\n");
        }catch(Exception ex){log.AppendText("操作未完成。"+ex.Message+"\r\n");}
        finally{busy=false;row.Enabled=choose.Enabled=home.Enabled=basis.Enabled=quality.Enabled=true;}
    }
}
internal static class Program
{
    [STAThread]static int Main(string[] args){
        string root=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),".minecraft");
        string name=Installer.DefaultBase,profile="balanced";
        if(args.Length==0){
            Application.EnableVisualStyles();Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new ControlRoom(root));return 0;
        }
        bool notify=args.Contains("--notify");
        var report=new StringBuilder();
        int rc=0;
        try{
            for(int i=1;i<args.Length;i++){
                switch(args[i]){
                    case "--root":root=args[++i];break;
                    case "--base":name=args[++i];break;
                    case "--profile":profile=args[++i];break;
                    case "--notify":break;
                    default:throw new ArgumentException("未知参数 "+args[i]);
                }
            }
            new Installer(root,name,s=>report.AppendLine(s)).Run(args[0],profile);
        }catch(Exception ex){report.AppendLine("操作未完成。"+ex.Message);rc=2;}
        using(var writer=new StreamWriter(Console.OpenStandardOutput(),new UTF8Encoding(false)))writer.Write(report.ToString());
        if(notify)MessageBox.Show(report.ToString(),"Littoral World 3.0",MessageBoxButtons.OK,rc==0?MessageBoxIcon.Information:MessageBoxIcon.Warning);
        return rc;
    }
}

