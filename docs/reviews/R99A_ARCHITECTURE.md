# R9.9-A Architecture — Camera Route State Ownership

Three diagrams, one per layer that this slice touches. They describe the state
after the change, not the plan.

## 1. Ownership: who produces camera state, who consumes it

The defect B01 fixed was a broken edge in this graph: `CameraManager` produced
plain `var`s, `CameraScreen` consumed them, and nothing carried the change
across. The revision edge is that carrier.

```mermaid
graph TD
    CM["CameraManager<br/>(plain vars: catalog, activeLens,<br/>qualityDecision, focusStatus)"]
    HOST["CameraCallbackHost<br/>(narrow interface)"]
    CTRL["CameraRouteController<br/>(pure Kotlin, JVM-testable)"]
    HOLDER["CameraRouteStateHolder<br/>(Compose adapter)"]
    VM["SpektraShotViewModel<br/>(manualState, latestManualCapture<br/>— observable)"]
    SCR["CameraScreen<br/>(cameraRevision param)"]
    CHIP["QualityModeChip<br/>(revision param)"]
    STRIP["CameraControlStrip<br/>(revision param)"]

    CM -->|"logState() → onStateChanged"| HOST
    HOST -->|"install / restore"| CTRL
    CTRL -->|"onRevision(n)"| HOLDER
    HOLDER -->|"returns Int"| SCR
    SCR -->|"revision"| CHIP
    SCR -->|"revision"| STRIP
    VM <-->|"manualState / latestCapture<br/>read-write via lambdas"| CTRL
    CHIP -->|"reads plain var"| CM
    STRIP -->|"reads plain var"| CM

    classDef broken fill:#fee,stroke:#c00,stroke-width:2px
    classDef fix fill:#efe,stroke:#0a0,stroke-width:2px
    class CM,CHIP,STRIP broken
    class CTRL,HOLDER fix
```

**Reading it:** the red nodes are the non-observable plain-var readers. The green
nodes are what makes their changes visible. Before the fix, the `onRevision` edge
did not exist — `CTRL` kept the counter in an internal `remember`, so `SCR`,
`CHIP` and `STRIP` were never invalidated.

## 2. Callback lifecycle: install, restore, and what happens in flight

`restore()` must put back *the previous* callbacks, not `null`, or it tears down
somebody else's subscription. And any probe still in flight at that moment must
not write state afterwards.

```mermaid
sequenceDiagram
    participant C as Compose
    participant H as CameraRouteStateHolder
    participant K as CameraRouteController
    participant Host as CameraCallbackHost
    participant Cam as Camera2

    C->>H: enter composition
    H->>K: install()
    K->>Host: save previous callbacks
    K->>Host: set own callbacks
    Note over K: installed = true

    C->>H: ON_START
    H->>K: onLifecycleStart()
    K->>K: round = ++probeRound
    K->>Host: probeManualCapabilities(cb)
    Host->>Cam: read Characteristics (async)

    alt probe returns while still current
        Cam-->>Host: caps
        Host-->>K: cb(caps)
        K->>K: round == probeRound → apply
        K->>Host: setManualState(bindCapabilities)
    else probe returns after restore()
        C->>H: leave composition
        H->>K: restore()
        K->>K: probeRound += 1 (invalidate in-flight)
        K->>Host: put back previous callbacks
        Cam-->>Host: caps (late)
        Host-->>K: cb(caps)
        K->>K: round != probeRound → drop
        Note over K: no state written
    end
```

**Reading it:** the `probeRound += 1` in `restore()` is what makes "navigated
away" mean "in-flight answers are void", without a separate `disposed` flag that
could be forgotten on reinstall.

## 3. Gate ordering: why the manifest is written twice

The tooling gate reads `INTERNAL_QA_MANIFEST.json`, and the APK gate produces the
APK that manifest describes. `BuildConfig.GIT_SHA` is a configure-time field, so
every rebuild is new bytes — which makes the ordering load-bearing, not cosmetic.

```mermaid
flowchart LR
    A["assembleDebug<br/>assembleRelease<br/>assembleInternalQa"] --> B["APK bytes<br/>(final at this point)"]
    B --> C["emit_release_manifest.py<br/>regenerate manifests"]
    C --> D["INTERNAL_QA_MANIFEST.json<br/>RELEASE_MANIFEST.json<br/><i>source.commit = receipt, else HEAD</i>"]
    D --> E{"scripts/tests<br/>manifest vs APK on disk"}
    E -->|"agree"| F["write receipt<br/>(only if all gates green)"]
    E -->|"disagree"| X["FAIL the gate"]
    F --> G["rebind manifests<br/>to receipt.sourceSha"]
    G --> H{"digest unchanged?"}
    H -->|"yes — only source.commit moved"| I["both writes agree<br/>gate green"]
    H -->|"no"| X

    classDef bad fill:#fee,stroke:#c00,stroke-width:2px
    classDef good fill:#efe,stroke:#0a0,stroke-width:2px
    class X bad
    class I good
```

**Reading it:** before this fix, `E` ran only at the very end. The tooling gate
therefore compared today's APK against yesterday's manifest and failed on every
run that changed application code — a failure that looked like a manifest bug
rather than a step-ordering bug.
