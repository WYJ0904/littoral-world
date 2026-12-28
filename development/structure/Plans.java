package survey.rigidcheck;

import java.util.*;

/** Relative building instructions. There are no expected trajectories or detonation times here. */
final class Plans {
    enum Material { IRON, PLANKS, TIMBER, MASONRY, GLASS }
    record Cell(int x, int y, int z, Material material) {}

    static List<Cell> build(String name) {
        var steps = new ArrayList<Cell>();
        switch (name) {
            case "iron", "overload", "braced" -> {
                for (int y=0; y<3; ++y) {
                    steps.add(new Cell(-2,y,0,Material.IRON));
                    if (name.equals("braced")) steps.add(new Cell(2,y,0,Material.IRON));
                }
                for (int x=-2; x<=2; ++x) steps.add(new Cell(x,3,0,Material.IRON));
            }
            case "stress" -> {
                // Four timber stacks on a common loading deck. Remove the piers one at a time.
                for (int y=0; y<3; ++y) for (int x : new int[]{-2,1}) for (int z : new int[]{-2,1})
                    steps.add(new Cell(x,y,z,Material.IRON));
                for (int y=3; y<6; ++y) for (int distance=0; distance<=2; ++distance)
                    for (int x=-3; x<=2; ++x) for (int z=-3; z<=2; ++z) {
                        int d = Math.min(Math.abs(x+2), Math.abs(x-1)) + Math.min(Math.abs(z+2), Math.abs(z-1));
                        if (d == distance) steps.add(new Cell(x,y,z,Material.PLANKS));
                    }
            }
            case "safe", "creeper", "tnt" -> house(steps);
            default -> throw new IllegalArgumentException(name);
        }
        return steps;
    }

    private static void house(List<Cell> steps) {
        // Two storeys, stone lower walls, an open timber porch, windows, upper floor and an eave.
        for (int y=0; y<=8; ++y) {
            var layer = new ArrayList<Cell>();
            for (int x=-3; x<=3; ++x) for (int z=-3; z<=4; ++z) {
                boolean side = Math.abs(x)==3, end = z==-2 || z==4;
                Material block = null;
                if (y==0 || y==4 || y==8) block = Material.PLANKS;
                else if (y<4) {
                    if (z==-2 && x%3==0) block = Material.TIMBER;
                    else if (z==4 || side && z>=0 || z==0 && Math.abs(x)>0) {
                        block = y==2 && (side && z==2 || z==4 && x==0) ? Material.GLASS : Material.MASONRY;
                    }
                } else if (z>=-2 && (side || end)) {
                    block = side && end ? Material.TIMBER :
                        y==6 && (side && Math.abs(z-1)<=1 || end && Math.abs(x)<=1) ? Material.GLASS : Material.PLANKS;
                }
                if (block != null) layer.add(new Cell(x,y,z,block));
            }
            // Build floors outwards from existing walls, keeping every placement face-connected.
            while (!layer.isEmpty()) {
                boolean advanced = false;
                for (var it = layer.iterator(); it.hasNext();) {
                    Cell c = it.next();
                    if (c.y==0 || steps.stream().anyMatch(p -> Math.abs(c.x-p.x)+Math.abs(c.y-p.y)+Math.abs(c.z-p.z)==1)) {
                        steps.add(c); it.remove(); advanced = true;
                    }
                }
                if (!advanced) throw new IllegalStateException("unreachable layer " + y);
            }
        }
    }
}
