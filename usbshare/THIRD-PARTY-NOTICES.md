# USB component licensing

The Android `:usbshare` module includes code derived from the ARCH-USB project and usbipdcpp. It is distributed under GPL-3.0; see `LICENSE` in this module. The dynamically linked usbipdcpp native component is provided under LGPL-3.0. Source and build instructions must be made available when redistributing binary APKs.

Windows USB support optionally installs:
- usbipd-win 5.3.0 (GPL-3.0, https://github.com/dorssel/usbipd-win)
- USBip 0.9.8.0 client bundle (pass-through upstream installer)

The components are optional and are not both enabled on the same Windows computer by ARCH Remote.
