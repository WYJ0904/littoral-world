"""Pure counter tests only. No game data, file writes, simulated worlds or acceptance claims."""
from pathlib import Path
import unittest
from unittest.mock import patch
import analyse


def sample(tick, wet=False, actual=False, **changes):
    return dict(dict(tick=str(tick), id="1", floodFeet=str(wet).lower(), inWater=str(actual).lower(),
                     alive="true", passenger="false", realBox="false", floodBox=str(wet).lower(),
                     jumping="false", onGround="true", feetGroundGap="0", air="300", floodEyes="false",
                     eyeWater="false", y="63", dx="0", dy="0", dz="0", flowX="0", flowZ="0", surface="64"),
                **changes)


def subject(rows):
    def read(path):
        return {"subjects.csv": [{"id":"1", "origin":"stock-r5"}],
                "outcomes.csv": [dict(id="1", test="true", samples=str(len(rows)), species="cow",
                                      wetTicks="0", floodEyeTicks="0", drownHits="0", status="observed")],
                "entities.csv": rows}[path.name]
    with patch.object(analyse, "rows", read):
        return analyse.animal_stats(Path("."))["individuals"]["1"]


class Metrics(unittest.TestCase):
    def test_delayed_flags_and_dry_window(self):
        rows = [sample(i) for i in range(34)]
        rows += [sample(34,True), sample(35,True,True), sample(36,False,True), sample(37)]
        result = subject(rows)
        self.assertEqual(result["contact"]["dryPreviousTicks"],20)
        self.assertEqual(result["observed"]["consecutiveFloodTicks"],1)
        self.assertEqual(result["examples"],[])

    def test_persistent_mismatch(self):
        result = subject([sample(1), sample(2,False,True), sample(3,True), sample(4,True)])
        self.assertEqual(result["examples"],[[2,"unexpectedWetFlag"],[4,"unexpectedDryFlag"]])

    def test_real_water_and_missing_samples(self):
        rows = [sample(1), sample(2,False,True,realBox="true"), sample(3,True,False),
                sample(6,True,False), sample(7,False,True,passenger="true")]
        result = subject(rows)
        self.assertEqual(result["examples"],[])
        self.assertIsNone(result["contact"])

    def test_drowning_needs_actual_exposure_and_air_drop(self):
        result = subject([sample(1,True,True,floodEyes="true",eyeWater="true"),
                          sample(2,True,True,floodEyes="true",eyeWater="true",air="299"),
                          sample(3,True,True,floodEyes="false",eyeWater="false")])
        self.assertEqual(result["observed"]["airLossTicks"],1)
        self.assertEqual(result["observed"]["consecutiveFloodEyeTicks"],1)

    def test_barrier_geometry_and_direction(self):
        def gauge(t, name, h, speed):
            return dict(probe=name, stage="gap3", tick=str(t), wet="true", x="3", z="8",
                        worldTop="63", bed=str(h), depth="0.2", normalFlow=str(speed))
        with patch.object(analyse,"rows",lambda _: [gauge(22,"gap",70,-.1),gauge(23,"gap",63,.3)]):
            gap = analyse.gauge_stats(None)["barrierStages"]["gap3"]["gap"]
        self.assertEqual(gap["firstTopMatchesBed"],23)
        self.assertAlmostEqual(gap["normalFlowFirst20"],.1)
        self.assertEqual(gap["bedRange"],[63,70])

    def test_separate_block_loss_and_material_change(self):
        records = [dict(group="ROAD",initial="andesite",final="air",x="2",z="4"),
                   dict(group="ROADBED",initial="sandstone",final="water",x="2",z="4"),
                   dict(group="FIELD",initial="farmland",final="dirt",x="5",z="8"),
                   dict(group="CONTAINER",initial="chest",final="chest",x="9",z="2")]
        with patch.object(analyse, "rows", lambda p: records if p.name=="final.csv" else []):
            with patch.object(Path, "glob", return_value=[]):
                result = analyse.land_stats(Path("."))
        self.assertEqual(result["multiLayerColumns"],1)
        self.assertEqual(result["deepestCut"],2)
        self.assertEqual(result["removedSolid"],{"ROAD":1,"ROADBED":1})
        self.assertEqual(result["netChanged"]["FIELD"],1)
        self.assertEqual(result["containers"],{"intact":1})


if __name__ == "__main__":
    unittest.main()
