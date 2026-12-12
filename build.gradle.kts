import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.work.DisableCachingByDefault

plugins {
    java
}

group = "top.mrxiaom.hologram"
version = "0.1.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.codemc.io/repository/maven-releases/")
}

dependencies {
    compileOnly("top.mrxiaom.hologram:VectorDisplays-API:1.2.0:for-plugin")
    compileOnly("com.github.retrooper:packetevents-spigot:2.13.0")
    compileOnly("dev.folia:folia-api:1.20.4-R0.1-SNAPSHOT")
    compileOnly("org.joml:joml:1.10.5")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(17)
}

tasks.processResources {
    inputs.property("version", project.version.toString())
    filesMatching("plugin.yml") { expand("version" to project.version.toString()) }
}

val namespace = "vectordisplays"
val resourcePack = layout.projectDirectory.dir("resource-pack")
val out = layout.projectDirectory.dir("out")
val packFileName = "${project.name}-resource-pack.zip"
val pluginJar = tasks.jar
val copiedJar = out.file(pluginJar.get().archiveFileName.get())

val generateArmSleeves by tasks.registering(GenerateArmSleeves::class) {
    resourceNamespace.set(namespace)
    classicModel.set(resourcePack.file("assets/$namespace/models/item/arm_classic.json"))
    slimModel.set(resourcePack.file("assets/$namespace/models/item/arm_slim.json"))
    outputDirectory.set(layout.buildDirectory.dir("generated/arm-sleeves"))
}

val resourcePackZip by tasks.registering(Zip::class) {
    from(resourcePack)
    from(generateArmSleeves.flatMap { it.outputDirectory })
    archiveFileName.set(packFileName)
    destinationDirectory.set(out)
    duplicatesStrategy = DuplicatesStrategy.FAIL
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

val copyPluginJar by tasks.registering(CopyPluginJar::class) {
    sourceJar.set(pluginJar.flatMap { it.archiveFile })
    targetJar.set(copiedJar)
}

tasks.assemble {
    dependsOn(resourcePackZip, copyPluginJar)
}

tasks.clean {
    delete(out.file(packFileName), copiedJar)
}

@DisableCachingByDefault(because = "复制单个已有的 JAR 比读取构建缓存更便宜")
abstract class CopyPluginJar : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourceJar: RegularFileProperty

    @get:OutputFile
    abstract val targetJar: RegularFileProperty

    @TaskAction
    fun copyJar() {
        sourceJar.get().asFile.copyTo(targetJar.get().asFile, overwrite = true)
    }
}

@CacheableTask
abstract class GenerateArmSleeves : DefaultTask() {
    @get:Input
    abstract val resourceNamespace: Property<String>

    private val namespace: String
        get() = resourceNamespace.get()

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val classicModel: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val slimModel: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    private data class Pixel(val index: Int, val direction: String, val from: List<Double>, val to: List<Double>)

    private val opposite = mapOf(
        "west" to "east", "east" to "west", "north" to "south", "south" to "north", "up" to "down", "down" to "up"
    )

    @TaskAction
    fun generate() {
        val output = outputDirectory.get().asFile
        check(output.deleteRecursively()) { "无法清理生成目录：$output" }
        val assets = output.resolve("assets/${namespace}")
        generateArm(assets, classicModel.get().asFile, "arm_classic", 224)
        generateArm(assets, slimModel.get().asFile, "arm_slim", 192)
    }

    private fun generateArm(assets: File, source: File, arm: String, count: Int) {
        val sourceModel = JsonSlurper().parse(source, "UTF-8") as Map<*, *>
        val pixels = (sourceModel["elements"] as List<*>).map { value ->
            val cell = value as Map<*, *>
            val (direction, face) = (cell["faces"] as Map<*, *>).entries.single()
            fun point(name: String) = (cell[name] as List<*>).map { (it as Number).toDouble() }
            Pixel(((face as Map<*, *>)["tintindex"] as Number).toInt(), direction as String, point("from"), point("to"))
        }.sortedBy(Pixel::index)
        check(pixels.map(Pixel::index) == (0 until count).toList()) {
            "$arm 的 tintindex 必须连续且与 ArmPixels 的像素数量一致"
        }
        val min = (0..2).map { axis -> pixels.minOf { it.from[axis] } }
        val max = (0..2).map { axis -> pixels.maxOf { it.to[axis] } }
        check(min.indices.all { min[it] < max[it] }) { "$arm 的手臂包围盒无效" }

        fun expand(point: List<Double>) = point.mapIndexed { axis, pos ->
            // 仿照原版袖层：包围盒每侧外扩 0.25，面内像素等比例铺满。
            val across = (pos - min[axis]) / (max[axis] - min[axis])
            kotlin.math.round((pos + 0.25 * (2 * across - 1)) * 1e9) / 1e9
        }

        // FIXED 绕中心翻转，复用 west、north 与两端靠 north 的各半。
        val shell = pixels.filter { pixel ->
            when (pixel.direction) {
                "west", "north" -> true
                "up", "down" -> pixel.from[2] + pixel.to[2] < min[2] + max[2]
                else -> false
            }
        }
        val half = shell.size
        check(half * 2 == count) { "$arm 无法等分为两个半壳" }
        val models = assets.resolve("models/item")
        val pivot = "${arm}_half_pivot"
        writeJson(models.resolve("$pivot.json"), mapOf(
            "parent" to "${namespace}:item/$arm",
            "display" to mapOf("fixed" to mapOf(
                "rotation" to listOf(0, 180, 0),
                "translation" to listOf(min[0] + max[0] - 16, 0, min[2] + max[2] - 16)
            ))
        ))

        // 与 ArmPixels.itemColors 同步：颜色先放半壳，主展示再附底层。
        val layers = mutableListOf(condition(0, model(arm, half until half + count)))
        for ((slot, pixel) in shell.withIndex()) {
            check(pixel.from.indices.count { pixel.from[it] == pixel.to[it] } == 1) {
                "$arm/${pixel.index} 必须是非退化的单像素平面"
            }
            val name = "arm_sleeves/$arm/${pixel.index}"
            val face = mapOf("texture" to "#white", "uv" to listOf(4, 4, 12, 12), "tintindex" to 0)
            writeJson(models.resolve("$name.json"), mapOf(
                "parent" to "${namespace}:item/$pivot",
                "elements" to listOf(mapOf(
                    "from" to expand(pixel.from), "to" to expand(pixel.to), "shade" to false,
                    // 内外共用颜色和开关，避免背面剔除使袖层内侧消失。
                    "faces" to mapOf(pixel.direction to face, opposite.getValue(pixel.direction) to face)
                ))
            ))
            layers.add(condition(slot + 2, model(name, listOf(slot))))
        }

        val layered = mapOf("type" to "composite", "models" to layers)
        writeJson(assets.resolve("items/$arm.json"), mapOf("model" to condition(1, layered, model(arm, 0 until count))))
    }

    private fun condition(index: Int, onTrue: Map<String, Any>, onFalse: Map<String, Any> = mapOf("type" to "empty")) =
        mapOf("type" to "condition", "property" to "custom_model_data", "index" to index,
            "on_true" to onTrue, "on_false" to onFalse)

    private fun model(name: String, indices: Iterable<Int>) = mapOf(
        "type" to "model", "model" to "${namespace}:item/$name",
        "tints" to indices.map { mapOf("type" to "custom_model_data", "index" to it, "default" to 0xffffff) }
    )

    private fun writeJson(file: File, value: Any) {
        file.parentFile.mkdirs()
        file.writeText(JsonOutput.toJson(value) + "\n")
    }
}
