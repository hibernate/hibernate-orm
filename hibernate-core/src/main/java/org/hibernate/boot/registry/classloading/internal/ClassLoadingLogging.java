package org.hibernate.boot.registry.classloading.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.Cause;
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

/// Resource and class lookup, linkage errors and temporary class loader selection.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 211000, max = 211999)
@ValidIdRange(min = 211001, max = 211099)
@SubSystemLogging(
		name = ClassLoadingLogging.NAME,
		description = "Resource and class lookup, linkage errors and temporary class loader selection"
)
@Internal
public interface ClassLoadingLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".boot.classloading";

	ClassLoadingLogging CLASS_LOADING_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			ClassLoadingLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Injecting JPA temp ClassLoader [%s] into BootstrapContext; was [%s]")
	void injectingJpaTempClassLoader(Object newLoader, Object oldLoader);

	@LogMessage(level = WARN)
	@Message(id = 211001, value = "LinkageError while attempting to load package: %s")
	void packageLinkageError(String packageName, @Cause LinkageError e);

	@LogMessage(level = TRACE)
	@Message(
			id = 211002,
			value = "No temp ClassLoader provided; using live ClassLoader to load potentially unsafe class: %s"
	)
	void usingLiveClassLoaderWithoutTempClassLoader(String className);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Package not found or no package-info.java: %s")
	void packageNotFound(String packageName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Trying via [ClassLoader.getResourceAsStream(\"%s\")]")
	void tryingClassLoader(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Trying via [new URL(\"%s\")]")
	void tryingUrl(String name);
}
