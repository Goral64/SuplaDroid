TERMUX_PKG_HOMEPAGE=https://github.com/SUPLA/supla-core
TERMUX_PKG_DESCRIPTION="SUPLA server and scheduler (supla-server, supla-scheduler)"
TERMUX_PKG_LICENSE="GPL-2.0-or-later"
TERMUX_PKG_MAINTAINER="Goral64"
TERMUX_PKG_VERSION="26.11.01"
TERMUX_PKG_REVISION=3
TERMUX_PKG_SRCURL=git+https://github.com/SUPLA/supla-core
TERMUX_PKG_GIT_BRANCH="v${TERMUX_PKG_VERSION}"
TERMUX_PKG_DEPENDS="cjson, libc++, libcurl, libpqxx, mariadb, openssl"
TERMUX_PKG_BUILD_DEPENDS="nlohmann-json"
TERMUX_PKG_BUILD_IN_SRC=true
TERMUX_PKG_AUTO_UPDATE=false

termux_step_configure() {
	# The Eclipse-generated makefiles call g++/gcc directly and use Debian paths.
	find supla-server/Release supla-scheduler/Release \( -name '*.mk' -o -name makefile \) -print0 |
		xargs -0 sed -i \
			-e 's|^\tg++ |\t$(CXX) |' \
			-e 's|^\tgcc |\t$(CC) |' \
			-e "s|-I/usr/include/|-I$TERMUX_PREFIX/include/|g" \
			-e 's|-L/usr/include/mysql ||' \
			-e 's| -lrt | |'
	# Reactions check their active hours in the user's time zone; Android has no
	# /usr/share/zoneinfo, so the time zones come with this package.
	sed -i "s|\"/usr/share/zoneinfo\"|\"$TERMUX_PREFIX/share/zoneinfo\"|" supla-server/src/date/tz.cpp
	grep -q "$TERMUX_PREFIX/share/zoneinfo" supla-server/src/date/tz.cpp
}

termux_step_make() {
	local inc="-I$TERMUX_PREFIX/include/cjson -I$TERMUX_PREFIX/include/mariadb"
	local libs="$LDFLAGS -L$TERMUX_PREFIX/lib/$TERMUX_HOST_PLATFORM -Wl,-rpath=$TERMUX_PREFIX/lib/$TERMUX_HOST_PLATFORM"
	local d
	for d in supla-server supla-scheduler; do
		make -C "$d/Release" -j "$TERMUX_PKG_MAKE_PROCESSES" \
			CC="$CC $CPPFLAGS $CFLAGS -D__TERMUX__ $inc" \
			CXX="$CXX $CPPFLAGS $CXXFLAGS -D__TERMUX__ $inc" \
			LIBS="$libs" \
			SSLDIR="$TERMUX_PREFIX" \
			INCMYSQL="$TERMUX_PREFIX/include/mariadb" \
			LIBMYSQL=mariadb \
			all
	done
}

termux_step_make_install() {
	install -Dm755 supla-server/Release/supla-server "$TERMUX_PREFIX/bin/supla-server"
	install -Dm755 supla-scheduler/Release/supla-scheduler "$TERMUX_PREFIX/bin/supla-scheduler"
	# From the builder image (Ubuntu tzdata), links resolved so the package holds plain files.
	rm -rf "$TERMUX_PREFIX/share/zoneinfo"
	mkdir -p "$TERMUX_PREFIX/share/zoneinfo"
	cp -rL /usr/share/zoneinfo/. "$TERMUX_PREFIX/share/zoneinfo/"
	test -f "$TERMUX_PREFIX/share/zoneinfo/Europe/Warsaw"
}
