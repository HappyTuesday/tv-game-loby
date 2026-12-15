package tv.gamelobby.android;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Immutable CPU-side library of Blender-authored BRM3 scenery Prefabs.
 * Thread-safe for background chunk construction; missing files degrade to null gracefully.
 */
final class BearRacerScenery {
    private static final String TAG = "BearRacer3D";

    final BearRacerMesh.RawMesh canopyTrunk;
    final BearRacerMesh.RawMesh canopyFoliage;
    final BearRacerMesh.RawMesh shrubFoliage;
    final BearRacerMesh.RawMesh desertScrubFoliage;
    final BearRacerMesh.RawMesh cliffRock;
    final BearRacerMesh.RawMesh desertRock;
    final BearRacerMesh.RawMesh palmTrunk;
    final BearRacerMesh.RawMesh palmFoliage;
    final BearRacerMesh.RawMesh cactusHero;
    final BearRacerMesh.RawMesh bundFacadeA;
    final BearRacerMesh.RawMesh bundFacadeB;
    final BearRacerMesh.RawMesh bundFacadeC;
    final BearRacerMesh.RawMesh pudongTower;
    final BearRacerMesh.RawMesh orientalPearl;
    final BearRacerMesh.RawMesh catseyeStud;

    interface Opener {
        InputStream open(String fileName) throws IOException;
    }

    private BearRacerScenery(Opener opener) {
        canopyTrunk = tryLoad(opener, "canopy-trunk.brm");
        canopyFoliage = tryLoad(opener, "canopy-foliage.brm");
        shrubFoliage = tryLoad(opener, "shrub-foliage.brm");
        desertScrubFoliage = tryLoad(opener, "desert-scrub-foliage.brm");
        cliffRock = tryLoad(opener, "cliff-rock.brm");
        desertRock = tryLoad(opener, "desert-rock.brm");
        palmTrunk = tryLoad(opener, "palm-trunk.brm");
        palmFoliage = tryLoad(opener, "palm-foliage.brm");
        cactusHero = tryLoad(opener, "cactus-hero.brm");
        bundFacadeA = tryLoad(opener, "bund-facade-a.brm");
        bundFacadeB = tryLoad(opener, "bund-facade-b.brm");
        bundFacadeC = tryLoad(opener, "bund-facade-c.brm");
        pudongTower = tryLoad(opener, "pudong-tower.brm");
        orientalPearl = tryLoad(opener, "oriental-pearl.brm");
        catseyeStud = tryLoad(opener, "catseye-stud.brm");
    }

    static BearRacerScenery load(final Context context) {
        return new BearRacerScenery(name -> context.getAssets().open("bear-racer/props/" + name));
    }

    static BearRacerScenery loadFromDirectory(final File dir) {
        return new BearRacerScenery(name -> new FileInputStream(new File(dir, name)));
    }

    private static BearRacerMesh.RawMesh tryLoad(Opener opener, String fileName) {
        try (InputStream in = opener.open(fileName)) {
            return BearRacerMesh.loadRaw(in);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Optional scenery prefab unavailable (" + fileName + ")", e);
            return null;
        }
    }
}
