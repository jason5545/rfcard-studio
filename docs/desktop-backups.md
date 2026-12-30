# Desktop backups over DIAG

The desktop app changes two files for the selected RF card in the modem's EFS. For card 0355 they are
`/rfc/0355_0_res.dat` and `/rfc/0355_0_cmn.dat`. Losing service after a change is recoverable through this
window only while the phone can still open DIAG and the modem answers EFS requests.

## Using a backup

1. Read the phone. Under **Undo**, choose **Back up now** to save the current state without changing the phone.
   Every write, removal and restore also makes a backup first. On a clean phone the backup records that both
   files were absent. An override containing the original pair is a different state.
2. In **Backups**, select a date and check the card, state and combo counts. Use a modified pair only if it
   previously worked on this phone. Confirm **Restore**. Restoring an absent pair removes both files.
   **Remove the override** also works without the firmware files when only one naming scheme is present.
   If both `_0` and `_0_0` files exist for the same card, supply the matching firmware so the app can select the right pair.
3. Wait for the read-back result. On a partial write or a removal error, read the phone again and check for
   leftover files before restarting. Restart the phone (or leave factory test mode) for changes to take effect.

Backups are under `replaced/` in the desktop app's data folder. Each new directory holds the files present
and a manifest. Backups for `_0_0` paths record both filenames, even for an absent pair. Older manifests apply only
to `_0` paths. The SHA-256 values cover the hardware scan, each file and, for a pair, the original RF files
from the selected firmware. The app checks the saved contents again before restoring. It also re-reads the
scan and the live files in the same DIAG session used for the change. A failed backup stops the operation.

A hardware scan can match more than one handset. The hashes check consistency, not ownership, provenance or
modem stability. Keep the folder private. The list disables older backups without a manifest, incomplete or
unreadable pairs, and pairs without matching original files. This includes a changed cmn that requires an
Android calibration module. No write is atomic across both
files and there is no automatic rollback after losing the connection.

## Why this does not cover the modem partitions

- The [Android backup](../app/src/main/java/im/hiroki/rfcardstudio/modem/PartitionBackups.kt) reads available
  block devices as root and packages the images with a manifest and manual recovery notes. The four targets are
  `modemst1`, `modemst2`, `fsg` and `fsc`. It requires at least `modemst1`.
- [Qualcomm remote storage](https://github.com/linux-msm/rmtfs) serves storage to the modem. Access to the
  modem's file API alone does not establish access to those underlying block devices.
- [qc_diag.py](https://github.com/bkerler/edl/blob/master/edlclient/Tools/qc_diag.py) has separate operations
  for NV export, EFS factory image export and individual file writes. Its factory image reader does not supply
  four block images or a corresponding four-partition restore. A recursive
  [EFS file export](https://github.com/catxeon/qcom-efs-browser) can also omit unreadable files and metadata.
- No public implementation reviewed established an end-to-end, rootless FTM DIAG partition restore on PLR110.
  The factory image commands were not tried on a phone. The desktop backup tests exercise a simulated modem
  with real MBN files. The 0355 scan is constructed from the MBN's device table.
