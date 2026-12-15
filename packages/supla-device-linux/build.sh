TERMUX_PKG_HOMEPAGE=https://github.com/SUPLA/supla-device
TERMUX_PKG_DESCRIPTION="SUPLA device for Linux (supla-device-linux), configured with a YAML file"
TERMUX_PKG_LICENSE="GPL-2.0-only"
TERMUX_PKG_MAINTAINER="Goral64"
TERMUX_PKG_VERSION="26.12"
TERMUX_PKG_SRCURL=git+https://github.com/SUPLA/supla-device
TERMUX_PKG_GIT_BRANCH="v${TERMUX_PKG_VERSION}"
TERMUX_PKG_DEPENDS="libandroid-spawn, libc++, libcurl, libyaml-cpp, openssl"
TERMUX_PKG_AUTO_UPDATE=false

termux_step_pre_configure() {
	# The program is an example inside the library repository.
	TERMUX_PKG_SRCDIR+="/extras/examples/linux"
	# OpenSSL 4 marks SSL_set1_host as deprecated; the build uses -Werror.
	CXXFLAGS+=" -Wno-error=deprecated-declarations"
	# posix_spawn is in Bionic only from Android 9.
	LDFLAGS+=" -landroid-spawn"
}

termux_step_post_get_source() {
	# On Android the common code assumes the SUPLA client app: device messages are left
	# out and logs go to logcat. Here it is a device, logging to its output.
	sed -i 's|^#ifdef __ANDROID__$|#if defined(__ANDROID__) \&\& !defined(SUPLA_LINUX)|' \
		src/supla-common/srpc.h src/supla-common/log.c
	grep -q 'defined(__ANDROID__) && !defined(SUPLA_LINUX)' src/supla-common/srpc.h ||
		termux_error_exit "srpc.h changed, check the patch"
	# Bionic headers bring in the termios baud rate macros (B4800...), which are also
	# field names in proto.h. Hide them while proto.h is read.
	local m macros="B4800 B9600 B19200 B38400 B57600 B115200"
	for m in $macros; do sed -i "1i #pragma push_macro(\"$m\")\n#undef $m" src/supla-common/proto.h; done
	for m in $macros; do echo "#pragma pop_macro(\"$m\")" >> src/supla-common/proto.h; done
	# Bionic has no pthread_cancel; the MQTT loop also stops on mqtt_loop_running = false.
	sed -i '/pthread_cancel(mqtt_deamon_thread);/d' extras/porting/linux/mqtt_client.cpp
}
