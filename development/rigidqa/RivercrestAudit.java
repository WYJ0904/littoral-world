package survey.rigidcheck;

import java.io.*;
import java.util.*;
import java.nio.file.*;
import java.util.regex.*;
import java.util.zip.*;

/** Read only the completed StreamE / Rivercrest overworld near this log's blast.
 * No game libraries, no save changes and no loading the world. */
public final class RivercrestAudit {
    static final Path STREAM=Path.of("work/V3/lab/StreamE").toAbsolutePath().normalize();
    static final Path WORLD=STREAM.resolve("saves/Rivercrest");
    static final List<String> materials=List.of("minecraft:iron_block","minecraft:spruce_planks",
        "minecraft:stripped_oak_log","minecraft:stone_bricks","minecraft:glass");
    static int cx,cy,cz;
    static int[] blocks=new int[5], items=new int[5], inventory=new int[5], outside=new int[5], expected=new int[5], losses;
    static int actorChunks, terrainChunks, objects, merged;
    static final Map<String,Integer> sources=new HashMap<>();
    static final Set<String> itemIds=new HashSet<>();
    static int preserved;
    static void safeFile(Path file)throws IOException {
        if (!file.toRealPath().startsWith(WORLD.toRealPath()) || Files.isSymbolicLink(file))
            throw new IOException("untrusted path");
    }
    public static void main(String[] args)throws Exception {
        var log=Files.readString(STREAM.resolve("observations/events/client.log"));
        if (!log.contains("Stopping!") || !log.contains("Saving worlds")
                || !Files.readString(STREAM.resolve("observations/events/exit.txt")).trim().equals("0"))
            throw new IllegalStateException("No clean exit marker");
        var site=Pattern.compile("blast BEGIN t=\\d+ site=BlockPos\\{x=(-?\\d+), y=(-?\\d+), z=(-?\\d+)").matcher(log);
        if (!site.find()) throw new IllegalArgumentException("blast site");
        cx=Integer.parseInt(site.group(1)); cy=Integer.parseInt(site.group(2)); cz=Integer.parseInt(site.group(3));
        var wave=Pattern.compile("blast LEDGER .*?removedItems=\\[([^\\]]+)\\] brokenGlass=(\\d+)").matcher(log);
        while (wave.find()) {
            losses=Arrays.stream(wave.group(1).split(", ")).mapToInt(Integer::parseInt).toArray();
            losses[4]+=Integer.parseInt(wave.group(2));
        }
        for (var step:Plans.build("blast")) {
            int type=step.material().ordinal();
            expected[type]++;
            String key=(cx+step.x())+","+(cy+step.y())+","+(cz+step.z());
            sources.put(key,type);
        }
        System.out.println("observedSite="+cx+" "+cy+" "+cz+" planned="+Arrays.toString(expected)+" knownLoss="+Arrays.toString(losses));
        Path base=Files.isDirectory(WORLD.resolve("dimensions/minecraft/overworld"))
            ? WORLD.resolve("dimensions/minecraft/overworld") : WORLD;
        for (var name:List.of("entities","region")) {
            var dir=base.resolve(name);
            safeFile(dir);
            try (var files=Files.newDirectoryStream(dir,"r.*.*.mca")) {
                for (var file:files) region(file,name.equals("entities"));
            }
        }
        var players=WORLD.resolve("players/data");
        if (Files.isDirectory(players)) {
            try (var files=Files.newDirectoryStream(players,"*.dat")) {
                for (var file:files) {
                    safeFile(file);
                    try (var in=new DataInputStream(new GZIPInputStream(Files.newInputStream(file)))) {
                        var root=root(in);
                        for (var item:list(root.get("Inventory"))) stack(map(item),inventory);
                        for (var item:list(root.get("inventory"))) stack(map(item),inventory);
                        System.out.println("playerInventoryKeys="+root.keySet().stream().filter(k->k.toLowerCase(Locale.ROOT).contains("inventory")).toList());
                    }
                }
            }
        }
        System.out.println("chunks="+terrainChunks+" entityChunks="+actorChunks+" targetMaterialEntities="+objects+" uniqueItemIds="+itemIds.size()+" mergedUnits="+merged);
        System.out.println("blocks="+Arrays.toString(blocks)+" preservedSource="+preserved+" fromSource="+sources.size());
        System.out.println("items="+Arrays.toString(items)+" inventory="+Arrays.toString(inventory)+" outsideOldArea="+Arrays.toString(outside));
        var fail=Pattern.compile("blast FAIL .*?source=(\\d+) changed=(\\d+).*?delta\\[[^\\]]+\\]=\\[([^\\]]+)\\] nativeLoss=(\\d+)").matcher(log);
        if (!fail.find()) throw new AssertionError("original failure line missing");
        if (Integer.parseInt(fail.group(1))!=sources.size() || Integer.parseInt(fail.group(2))!=sources.size()-preserved)
            throw new AssertionError("source discrepancy");
        var reported=Arrays.stream(fail.group(3).split(", ")).mapToInt(Integer::parseInt).toArray();
        if (Integer.parseInt(fail.group(4))!=Arrays.stream(losses).sum()) throw new AssertionError("loss disagreement");
        var missing=new int[materials.size()];
        int priorIron=log.contains("iron PASS ")?Plans.build("iron").size():0;
        for (int i=0;i<materials.size();i++) {
            missing[i]=expected[i]+(i==0?priorIron:0)-losses[i]-blocks[i]-items[i]-inventory[i];
            if (reported[i]+outside[i]+losses[i]!=0) throw new AssertionError("unexplained old-box discrepancy "+materials.get(i));
            if (missing[i]!=0) throw new AssertionError("unaccounted "+materials.get(i)+" "+missing[i]);
        }
        if (itemIds.size()!=objects) throw new AssertionError("nonunique item identities");
        System.out.println("PASS originalDelta="+Arrays.toString(reported)+" exactDeficit="+Arrays.toString(missing)
            +" priorIron="+priorIron+" materialUnits="+Arrays.stream(expected).sum());
    }

    static void region(Path file,boolean actors)throws IOException {
        String[] parts=file.getFileName().toString().split("\\.");
        int rx=Integer.parseInt(parts[1]), rz=Integer.parseInt(parts[2]);
        if (rx*512>cx+144 || (rx+1)*512<cx-144 || rz*512>cz+144 || (rz+1)*512<cz-144) return;
        safeFile(file);
        try (var f=new RandomAccessFile(file.toFile(),"r")) {
            for (int slot=0; slot<1024; slot++) {
                int x=rx*32+(slot&31),z=rz*32+(slot>>5);
                if (Math.abs(x*16+8-cx)>144 || Math.abs(z*16+8-cz)>144) continue;
                f.seek(slot*4L);
                int sector=f.readInt()>>>8;
                if (sector<2) continue;
                f.seek(sector*4096L);
                int length=f.readInt()-1;
                int method=f.readUnsignedByte();
                if (length<0 || length>(8<<20)) throw new IOException("oversized region entry");
                var bytes=new byte[length];
                f.readFully(bytes);
                InputStream raw=new ByteArrayInputStream(bytes);
                InputStream compressed=switch(method) {
                    case 1 -> new GZIPInputStream(raw);
                    case 2 -> new InflaterInputStream(raw);
                    case 3 -> raw;
                    default -> throw new IOException("unsupported compression "+method);
                };
                try (var in=new DataInputStream(new BufferedInputStream(compressed))) {
                    var root=root(in);
                    if (actors) {
                        actorChunks++;
                        for (var it:list(root.get("Entities"))) entity(map(it));
                    } else {
                        terrainChunks++;
                        for (var it:list(root.get("sections"))) section(map(it),x,z);
                    }
                }
            }
        }
    }

    static int stack(Map<String,Object> stack,int[] totals) {
        int index=materials.indexOf(stack.getOrDefault("id",""));
        if (index>=0) totals[index]+=((Number)stack.getOrDefault("count",1)).intValue();
        return index;
    }
    static void entity(Map<String,Object> e) {
        var pos=list(e.get("Pos"));
        if (pos.size()!=3) return;
        double x=((Number)pos.get(0)).doubleValue(), y=((Number)pos.get(1)).doubleValue(),z=((Number)pos.get(2)).doubleValue();
        double dist=Math.max(Math.max(Math.abs(x-cx-.5),Math.abs(y-cy-.5)),Math.abs(z-cz-.5));
        var item="minecraft:item".equals(e.get("id"))?map(e.get("Item")):Map.<String,Object>of();
        int type=stack(item,items);
        if (type>0) {
            int units=((Number)item.getOrDefault("count",1)).intValue();
            objects++; merged+=units-1;
            var uuid=e.get("UUID");
            if (uuid==null) throw new AssertionError("missing item identity");
            itemIds.add(uuid instanceof int[] a?Arrays.toString(a):uuid.toString());
            if (!(x+.125>cx-64 && x-.125<cx+65 && y+.25>cy-64 && y<cy+65 && z+.125>cz-64 && z-.125<cz+65))
                outside[type]+=units;
            if (dist>37 || units>1 || type==2)
                System.out.println("loose "+materials.get(type)+" count="+units+" at="+pos+" maxOffset="+dist+" age="+e.get("Age"));
        }
        for (var s:map(e.get("equipment")).values()) if (stack(map(s),inventory)>0) System.out.println("holder="+e.get("id")+" at="+pos);
        for (var s:list(e.get("Inventory"))) if (stack(map(s),inventory)>0) System.out.println("inventoryHolder="+e.get("id")+" at="+pos);
    }
    static void section(Map<String,Object> section,int x,int z) {
        var state=map(section.get("block_states"));
        var palette=list(state.get("palette"));
        if (palette.isEmpty()) return;
        int[] target=new int[palette.size()];
        boolean found=false;
        for (int i=0;i<target.length;i++) {
            var entry=palette.get(i);
            var str=entry instanceof String text?text:map(entry).getOrDefault("id",map(entry).getOrDefault("","")).toString();
            if (str.indexOf('[')>0) str=str.substring(0,str.indexOf('['));
            target[i]=materials.indexOf(str);
            if (target[i]>=0) found=true;
        }
        if (!found) return;
        int y=((Number)section.get("Y")).intValue();
        long[] packed=(long[])state.get("data");
        int bits=Math.max(4,32-Integer.numberOfLeadingZeros(target.length-1));
        int per=64/bits;
        for (int i=0;i<4096;i++) {
            int slot=target.length==1?0:(int)(packed[i/per]>>>(bits*(i%per)))&((1<<bits)-1);
            int type=target[slot];
            if (type<0) continue;
            int u=x*16+(i&15),v=y*16+(i>>8),w=z*16+((i>>4)&15);
            if (Math.abs(u-cx)>66 || Math.abs(w-cz)>70 || Math.abs(v-cy)>63) continue;
            blocks[type]++;
            String key=u+","+v+","+w;
            if (sources.getOrDefault(key,-1)==type) preserved++;
            else if (type>0) System.out.println("elsewhere "+materials.get(type)+" "+key);
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String,Object> map(Object v) {return v instanceof Map<?,?> m?(Map<String,Object>)m:Map.of();}
    static List<?> list(Object value) {return value instanceof List<?> a?a:List.of();}
    static Map<String,Object> root(DataInputStream in)throws IOException {
        if (in.readUnsignedByte()!=10) throw new IOException("compound root expected");
        in.readUTF();
        return map(tag(in,10,0));
    }
    static int n(DataInputStream in)throws IOException {
        int count=in.readInt();
        if (count<0 || count>2097152) throw new IOException("bad array size");
        return count;
    }
    static Object tag(DataInputStream in,int type,int depth)throws IOException {
        if (depth>64) throw new IOException("deep tag");
        return switch(type) {
            case 1 -> in.readByte();
            case 2 -> in.readShort();
            case 3 -> in.readInt();
            case 4 -> in.readLong();
            case 5 -> in.readFloat();
            case 6 -> in.readDouble();
            case 7 -> {in.skipNBytes(n(in)); yield "";}
            case 8 -> in.readUTF();
            case 9 -> {
                int kind=in.readUnsignedByte(),length=n(in);
                var a=new ArrayList<Object>(Math.min(length,300));
                for (int i=0;i<length;i++) a.add(tag(in,kind,depth+1));
                yield a;
            }
            case 10 -> {
                var m=new HashMap<String,Object>();
                int key;
                while ((key=in.readUnsignedByte())!=0) m.put(in.readUTF(),tag(in,key,depth+1));
                yield m;
            }
            case 11 -> {
                int count=n(in);
                if (count!=4) {in.skipNBytes(count*4L);yield "";}
                yield new int[]{in.readInt(),in.readInt(),in.readInt(),in.readInt()};
            }
            case 12 -> {
                long[] a=new long[n(in)];
                for (int i=0;i<a.length;i++) a[i]=in.readLong();
                yield a;
            }
            default -> throw new IOException("unexpected tag type "+type);
        };
    }
}
