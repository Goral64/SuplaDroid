TERMUX_PKG_HOMEPAGE=https://github.com/Goral64/SuplaDroid
TERMUX_PKG_DESCRIPTION="Private SUPLA server (Cloud, supla-server, MariaDB) on an Android phone"
TERMUX_PKG_LICENSE="GPL-3.0"
TERMUX_PKG_MAINTAINER="Goral64"
TERMUX_PKG_VERSION="@SDR_VERSION@"
TERMUX_PKG_SKIP_SRC_EXTRACT=true
TERMUX_PKG_PLATFORM_INDEPENDENT=true
TERMUX_PKG_DEPENDS="bash, coreutils, curl, iproute2, mariadb (>= 2:11.8), mariadb (<< 2:11.9), nginx, openssl-tool, php, php-fpm, php-gd, php-sodium, procps, supla-core, tar"
TERMUX_PKG_CONFFILES="etc/my.cnf.d/supladroid.cnf"

termux_step_make_install() {
	install -Dm755 "$TERMUX_PKG_BUILDER_DIR/files/suplad" "$TERMUX_PREFIX/bin/suplad"
	sed -i -e "s|@SDR_VERSION@|$TERMUX_PKG_VERSION|" \
		-e "s|/data/data/com.termux/files/usr|$TERMUX_PREFIX|g" "$TERMUX_PREFIX/bin/suplad"
	install -Dm644 "$TERMUX_PKG_BUILDER_DIR/files/supladroid.cnf" "$TERMUX_PREFIX/etc/my.cnf.d/supladroid.cnf"
	install -Dm644 "$TERMUX_PKG_BUILDER_DIR/files/panel/index.php" "$TERMUX_PREFIX/share/supladroid/panel/index.php"
}
