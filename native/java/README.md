`GlTest.java` is compiled to `app/src/main/assets/swift-gltest.jar`:

    javac --release 17 -cp lwjgl.jar:lwjgl-3.3.3-merged-modules.jar -d out GlTest.java && jar cf swift-gltest.jar -C out GlTest.class

using the pinned LWJGL jars from `catalog/components.json`.
