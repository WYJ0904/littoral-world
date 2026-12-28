package littoral;

public record Config(int disaster) {
 public static Config cfg=new Config(2); public static Config current(){return cfg;}
 public int radius(){return 48;} public int physics(){return 2;}
 public int maxBodies(){return 112;} public int severity(){return 65;}
}
