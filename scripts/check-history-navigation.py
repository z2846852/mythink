"""Source-level guard in addition to the Android unit/build checks."""
from pathlib import Path
import re
from xml.etree import ElementTree as ET

root = Path(__file__).resolve().parents[1]
manifest = ET.parse(root / "app/src/main/AndroidManifest.xml").getroot()
ns = "{http://schemas.android.com/apk/res/android}"
names = {node.attrib.get(ns + "name") for node in manifest.iter()}
assert all(name in names for name in {".GalleryActivity", ".ComputerAlbumActivity", ".MainActivity"})
assert not names.intersection({
    ".AlbumIngestActivity",
    ".StorageInventoryActivity",
    ".AlbumIngestJob",
    ".AlbumIngestService",
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.RUN_USER_INITIATED_JOBS",
})

package = root / "app/src/main/java/com/z2846852/mysoul"
source = lambda basename: (package / (basename + ".kt")).read_text(encoding="utf-8")
chrome = source("ThinkTabChrome")
tabs = chrome.split("val tabs = listOf(", 1)[1].split("fun selected(", 1)[0]
assert re.findall(r'Tab\([^\n]*?, "([^"]+)"', tabs) == ["时间线", "日记", "相册", "认知", "财务"]
assert 'tap(a, "首页"' in chrome and 'if (target == MainActivity::class.java) intent.putExtra(MAIN_EXTRA, entry)' in chrome
assert "Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP" in chrome
for retired in ("AlbumIngestActivity", "AlbumIngestWorker", "AlbumExperimentSettings", "StorageInventoryActivity"):
    assert not (package / (retired + ".kt")).exists(), retired
main = source("MainActivity")
assert "IngestRuntime.resumeOptedIn" not in main and "openBackup()" not in main
assert "ThinkLastTab.restoredEntry(ThinkLastTab.read(this))" in main
assert "keyboard(false);d.dismiss()" in main and "home.setOnClickListener{close(toHome=true)}" in main
assert 'else if(closeToHome)goHome()' in main
pc = source("ComputerAlbumActivity")
assert all(needle in pc for needle in ("current.folders(credential)", "current.thumbnail(credential", "current.facets(credential", "home = { ThinkTabChrome.toHome"))
assert not any(needle in pc for needle in ("IngestRuntime", "AlbumReviewPanel", "AlbumTransferPanel", '"文件互传"'))
phone = source("GalleryActivity")
assert "ThinkTabChrome.home(this){dialog.dismiss();" in phone
assert 'toolbarChip("电脑相册")' in phone
print("My Think native history navigation and read-only gallery entry checks passed")
