plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.oupao.wiz"
    // 设置界面用 COUI（ColorOS 17 凝光视效）；COUI 的 AAR 元数据要求 compileSdk 37.1。
    compileSdk = 37
    compileSdkMinor = 1
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "io.github.hexue3.oupao"
        // COUI 组件运行门槛是 API 31；模块本身的目标机型是 ColorOS 16/17。
        minSdk = 31
        targetSdk = 29
        versionCode = 4847
        versionName = "5.0-" + versionCode
        // 3317：只保留手机架构。依赖（androidx.graphics.path）自带 x86/x86_64 也要剔掉。
        // 目标设备全是 arm64（ColorOS 手机），其余架构纯属占体积。
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            // 发行产物：R8 压缩 + 混淆 + 资源收缩，用 debug key 签名以便覆盖安装。
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            // 实际发货的也是这个：R8 会压缩 Compose/COUI dex，proguard-rules.pro 保住本模块的包。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
            freeCompilerArgs.addAll("-jvm-default=enable", "-opt-in=kotlin.RequiresOptIn")
        }
    }

    packaging {
        resources {
            // xposed metadata 必须原样打包
            excludes += setOf(
                "META-INF/*.version",
                // 3317：依赖自带的许可证/构建元数据，运行时用不到
                "META-INF/androidx/**/LICENSE.txt",
                "META-INF/com/android/build/gradle/**",
                "META-INF/version-control-info*",
                // coroutines 的调试探针（只有开 DebugProbes 才用）
                "DebugProbesKt.bin"
            )
            merges += setOf("META-INF/xposed/*")
        }
        jniLibs.useLegacyPackaging = false
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    // 本机离线出包；vital-lint 需要的产物不在离线缓存里，也从不是本项目的检查项。
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    compileOnly("io.github.libxposed:api:102.0.0")
    // 3146：App 不自建 SharedPreferences；钩子进程读框架提供的远程 prefs，写入走 service 通道。
    implementation("io.github.libxposed:service:102.0.0")

    // 设置界面只用 COUI，不再保留其它 UI 组件库。
    val composeBom = platform("androidx.compose:compose-bom:2025.04.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.1")
    // ColorOS「通知与控制中心」里注入的偏好页是 androidx.preference 写的，
    // 只在编译期引用；App 侧由系统框架提供，dex 不打包。
    compileOnly("androidx.preference:preference:1.2.1")
    // 4161：角落热区抢流用 InputMonitor（InputChannel / InputEventReceiver 是 @hide），
    // 仅编译期引用工作区 toolchain 的完整 framework；运行期由系统提供，不进 APK。
    compileOnly(files(rootDir.resolve("../toolchain/android-all.jar")))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.foundation:foundation-layout")
    implementation("androidx.compose.runtime:runtime")
    // COUI 拉起的 compose 1.13 依赖 annotation 1.10，离线缓存里只有 1.11；
    // 注解库只影响编译期元数据，直接升到已缓存版本即可。
    implementation("androidx.annotation:annotation-jvm:1.11.0")
    // COUI（ColorOS 17 凝光视效）是设置界面唯一的 UI 组件库。
    implementation("io.github.itoseo:coui:0.0.1-alpha17")
    implementation("io.github.itoseo:coui-icons:0.0.1-alpha17")
}

// COUI/compose 1.13 会把 activity 传递升到 1.12。1.12 的 PredictiveBackHandler 改走
// androidx.navigationevent（activity-compose 1.12 里先读 LocalNavigationEventDispatcherOwner，
// 再拼 BackHandlerDispatcherCompat），在 ColorOS 17 上拿不到 onBackProgressed；
// 4073（Miuix 版）用的是 activity 1.10.1 的 OnBackPressedDispatcher + OnBackAnimationCallback，
// 跟手返回是好的。这里把 activity 固定回 1.10.1，保持与 4073 同一套返回实现。
configurations.configureEach {
    resolutionStrategy {
        force(
            "androidx.activity:activity:1.10.1",
            "androidx.activity:activity-ktx:1.10.1",
            "androidx.activity:activity-compose:1.10.1",
        )
    }
}

// Compose 的 group mapping 生成器是可选工具，产物不在离线缓存里；发行产物不需要它。
tasks.matching { it.name.contains("ComposeMapping") }
    .configureEach { enabled = false }

// 打包前自动同步 META-INF/xposed/module.prop 的 version/versionCode，
// 避免历史遗留写死 4.0-4443 导致 LSPosed 管理器显示的模块版本与实际不一致。
val syncXposedModuleProp by tasks.registering {
    doLast {
        val f = file("src/main/resources/META-INF/xposed/module.prop")
        if (f.exists()) {
            val txt = f.readText(Charsets.UTF_8)
                .replace(Regex("(?m)^version=.*$"), "version=${android.defaultConfig.versionName}")
                .replace(Regex("(?m)^versionCode=.*$"), "versionCode=${android.defaultConfig.versionCode}")
            f.writeText(txt, Charsets.UTF_8)
        }
    }
}
tasks.named("preBuild") { dependsOn(syncXposedModuleProp) }
