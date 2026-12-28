"""Compile against the local 26.4.1 modules and exercise the render maths without launching the game."""
import os
from pathlib import Path
import subprocess
import tempfile

here = Path(__file__).resolve().parent
root = here.parents[1]
jdk = Path(os.environ.get("MC_JDK", Path(os.environ["APPDATA"]) / ".minecraft/runtime/java-runtime-epsilon")) / "bin"
cp = (root / "development/cp/cp.txt").read_text(encoding="utf-8-sig").strip()
src = root / "src/World/src"
sources = sorted((src / "dynamics").rglob("*.java"))
with tempfile.TemporaryDirectory(dir=here) as out:
    subprocess.run([jdk / "javac.exe", "-J-Duser.language=en", "@development/cp/compile.args",
                    "-d", out, "-sourcepath", src, here / "RigidMotionTest.java", *sources],
                   cwd=root, check=True)
    shadow = subprocess.check_output([jdk / "javap.exe", "-p", "-classpath", cp,
        "net.irisshaders.iris.shadows.ShadowRenderer"], cwd=out, text=True)
    signature = ("void extractVisibleEntities(net.minecraft.client.Camera, "
                 "net.minecraft.client.renderer.culling.Frustum, net.minecraft.client.DeltaTracker, "
                 "net.minecraft.client.renderer.state.level.LevelRenderState);")
    if signature not in shadow:
        raise RuntimeError("Iris shadow hook differs from the pinned 1.12.5 signature")
    print(f"Compiled {len(sources)} dynamics sources; Iris shadow hook signature present.", flush=True)
    subprocess.run([jdk / "java.exe", "-Xms16m", "-Xmx128m", "-Duser.language=en",
                    "-cp", out + os.pathsep + cp, "dynamics.visual.RigidMotionTest"], cwd=out, check=True)
