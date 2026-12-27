# mozc

かな漢字変換。自作 IME の Kanakana の `mozc` モジュールから、変換に要るものだけを写した。

- 写したもの: `libmozc.so`（arm64 のみ）、`mozc.data`、`proto/`、`MozcJNI.java`、ライセンス類（`assets/licenses/`、APK にも入る）
- ここで書いたもの: `Converter.kt`、`ProfileKey.kt`
- 更新: 上の 4 つを Kanakana から写し直す。`libmozc.so` と `mozc.data` は必ず同じビルドの組にする。
