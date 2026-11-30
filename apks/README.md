# Archived Black Shark APKs

- `黑鲨装备箱_v5.8.8.apk` (`com.blackshark.flutter_toolbox`, 182 MB) — split into 90 MB parts (`*.part_00`..`02`) to stay under GitHub's 100 MB file limit.
- `com.blackshark.toolbox.mi_3.07.28-88_minAPI24(arm64-v8a,armeabi-v7a,x86,x86_64)(nodpi)_apkmirror.com.apk` (62.4 MB).

## Reassemble & Verify
```bash
cat 黑鲨装备箱_v5.8.8.apk.part_* > 黑鲨装备箱_v5.8.8.apk
sha256sum -c SHA256SUMS.txt
```
