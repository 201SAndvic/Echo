# Echo 本机转写构建

默认源码构建保留按需下载的 SenseVoice、XAsr 和原有短句加速。SM8650 新版按段省电还需要 ARM64 双图运行库。语音模型依然由用户手动下载。

## 本地验证双图

可以按 tools/qnn8/dual/build.sh 构建。此次本地验证使用上游 0.10.2 APK 内的库和对应声明。将已下载的原包放到 build/upstream-0102.apk，在仓库根目录执行以下 Python 3.11+ 脚本准备双图目录。

~~~python
from pathlib import Path
import hashlib, zipfile

apk = Path("build/upstream-0102.apk")
with apk.open("rb") as src:
    if hashlib.file_digest(src, "sha256").hexdigest() != "890418d2e6537e40383da4b95460e1b76af26e98dcf94b6f76c959c8944fe10e":
        raise ValueError("上游包不匹配")
with zipfile.ZipFile(apk) as z:
    for entry in ("lib/arm64-v8a/libtaosheng_dual.so", "assets/dual-notices.txt"):
        out = Path("build/echo-native/dual") / entry.replace("lib/", "jni/", 1)
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_bytes(z.read(entry))
~~~

使用 JDK 21 运行 ./gradlew :app:compileReleaseKotlin -PdualNative=build/echo-native/dual。未传该参数时不会启用双图。可选的 VoxNexus 和麒麟验证目录分别使用 -PvoxCpuNative 和 -PkirinNative，小米的双图路径不依赖这两项。

## 发布前

检查各组件的分发许可，保留对应声明。环境音编码器和 heads.npz 不随源码或安装包分发。用户在环境音或夜间设置中主动选择下载后，应用从上游固定提交获取编码器，校验 SHA-256 后在本机使用。原生库含上游校准参数，来源见 tools/taosheng-tiny/README.md。真机上需检查最近使用的引擎、连续短句与长段混合、回退及耗电。
