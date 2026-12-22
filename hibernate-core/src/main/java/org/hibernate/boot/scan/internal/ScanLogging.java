package org.hibernate.boot.scan.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Scanner selection, configuration and missing scanner support.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 216000, max = 216999)
@ValidIdRange(min = 216001, max = 216099)
@SubSystemLogging(
		name = ScanLogging.NAME,
		description = "Scanner selection, configuration and missing scanner support"
)
@Internal
public interface ScanLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".boot.scan";

	ScanLogging SCAN_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			ScanLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(
			id = 216001,
			value = "No ScanningProvider available (to enable scanning add 'hibernate-scan-jandex' dependency or supply a custom ScanningProvider)"
	)
	void noScanningProviderAvailable();

	@LogMessage(level = WARN)
	@Message(id = 216002, value = "Multiple ScanningProvider services available; using '%s'")
	void multipleScanningProvidersAvailable(String scannerClassName);

	@LogMessage(level = WARN)
	@Message(
			id = 216003,
			value = "Scanning was triggered, but no ScanningProvider available; did you forget to add 'hibernate-scan-jandex' dependency?"
	)
	void scanningWithoutProvider();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Injecting Scanner [%s] into BootstrapContext; was [%s]")
	void injectingScanner(Object newScanner, Object oldScanner);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Injecting ArchiveDescriptorFactory [%s] into BootstrapContext; was [%s]")
	void injectingArchiveDescriptorFactory(Object newFactory, Object oldFactory);
}
