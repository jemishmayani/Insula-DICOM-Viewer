# The vertebra network

The spine labels recognize each vertebra with a small 3D network (about 1.6 million weights, 1.4 MB). This folder trains it; the app runs it in plain Java (`core/src/com/insula/dicomviewer/SpineNet.java`) on the phone or computer, with no connection and no other library.

| Part | What it does |
|---|---|
| `scans.py` | Says which VerSe scans train the network, which are used to choose settings, and which only test it. No person is in two of these |
| `spine_net.py` | The network, its training, the export of the weights, and a check that the Java code gives the same numbers |
| `../../tests/python/spine_fetch.py` | Downloads VerSe and keeps, for each scan, the two small volumes the app would make of it |

**Input.** The CT averaged onto a 3 mm grid. **Output.** A map of vertebra centres, and for each 6 mm voxel how likely each level is (C1–C7, T1–T13, L1–L6). `SpineNet.count` then numbers all vertebrae together: each is one level below the one above it, at the spacing a spine has, and it says how sure it is of each name.

**To train it again**, run the GitHub job *Spine label accuracy (VerSe)* three times: `fetch` once, `train`, then `labels` with the new weights' cache key. `train` prints the weights at the end of its log, between BEGIN-WEIGHTS and END-WEIGHTS, as base64; decoded, they are `core/res/spine_net.bin`. After changing the network or its input, compare both versions with `SpineNetDump` and `spine_net.py check`. The settings of the count (`SpineNet`: EVIDENCE to HEAT0; `Spine`: PLAIN, ASK) are chosen with `SpineCount` on the `tune` scans only.

The training data is VerSe (CC BY-SA 4.0), see [THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md).
