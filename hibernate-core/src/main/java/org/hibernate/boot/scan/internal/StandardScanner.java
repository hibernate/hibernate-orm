package org.hibernate.boot.scan.internal;

import org.hibernate.boot.archive.spi.ArchiveDescriptor;
import org.hibernate.boot.jaxb.configuration.spi.JaxbPersistenceImpl;
import org.hibernate.boot.scan.spi.Scanner;
import org.hibernate.boot.scan.spi.ScanningResult;

import java.net.URL;

import static org.hibernate.boot.scan.internal.ScanLogging.SCAN_LOGGER;

/// Standard implementation of [Scanner] used in cases
///
/// @author Steve Ebersole
public class StandardScanner implements Scanner {
	public StandardScanner() {
	}

	@Override
	public ScanningResult scan(URL... boundaries) {
		SCAN_LOGGER.scanningWithoutProvider();
		return ScanningResult.NONE;
	}

	@Override
	public ScanningResult jpaScan(ArchiveDescriptor rootArchive, JaxbPersistenceImpl.JaxbPersistenceUnitImpl jaxbUnit) {
		SCAN_LOGGER.scanningWithoutProvider();
		return ScanningResult.NONE;
	}
}
