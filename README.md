# JinkraLoad

在 TAB 里轮流显示内存、CPU、带宽和 TPS。

## 要求

Windows 上的 Paper 1.21 以上（Leaf、Purpur 等同系核心也可以），Java 22 以上，并装有 [PlaceholderAPI](https://modrinth.com/plugin/placeholderapi)。别的系统上能用，但带宽一直是 0。

## 说明

| 变量 | 显示 |
| --- | --- |
| `%jinkra_load%` | 仪表条加数字，内存、CPU、带宽、TPS 每 4 秒换一项，平滑滑到下一项 |
| `%jinkra_load_lite%` | 同上，直接切换，人多时更省流量 |
| `%jinkra_stats%` | 同样几项的纯数字，给程序读 |

显示的文字是 MiniMessage 格式，用在 TAB 的顶部、底部。

- **内存**：整台服务器真正用掉的量。Java 预先占住但还空着的、攒着没清理的临时内存都不算，免得一直显示快满了。
- **带宽**：整台服务器的上传速度，按 100 Mbps 算比例。带宽不同要改源码里的 `LINK_BPS` 再编译。
- **TPS**：装它的那个子服最近 5 秒的平均值，满格是 20。

## 安装

从 [Releases](https://github.com/Jinkra/JinkraLoad/releases) 下载 `JinkraLoad.jar`，放进 `plugins/PlaceholderAPI/expansions`，执行 `/papi register JinkraLoad.jar`，不用重启。

## 编译

需要 JDK 25 以上。把依赖放进 `libs` 文件夹：

- `libraries`：启动过一次的 Paper 或 Leaf 1.21.11 服务端生成的依赖文件夹，整个复制过来
- `PlaceholderAPI-*.jar`

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1 -Jdk "JDK 所在的文件夹"
```

成品是 `dist\JinkraLoad.jar`。

© Made by [Jinkra](https://jinkra.slatt.cn)
