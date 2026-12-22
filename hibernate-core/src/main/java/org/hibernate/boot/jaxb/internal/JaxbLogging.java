package org.hibernate.boot.jaxb.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;
import org.hibernate.type.SerializationException;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.Cause;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Reading XML sources, cached mappings, parsing, schemas and namespace resolution.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 213000, max = 213999)
@ValidIdRange(min = 213001, max = 213099)
@SubSystemLogging(
		name = JaxbLogging.NAME,
		description = "Reading XML sources, cached mappings, parsing, schemas and namespace resolution"
)
@Internal
public interface JaxbLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".boot.jaxb";

	JaxbLogging JAXB_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JaxbLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = INFO)
	@Message(id = 213001, value = "Reading mappings from file: %s")
	void readingMappingsFromFile(String path);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Reading mappings from InputStream")
	void readingMappingsFromInputStream();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Reading mappings from InputStream access")
	void readingMappingsFromInputStreamAccess();

	@LogMessage(level = INFO)
	@Message(id = 213002, value = "Reading mappings from cache file: %s")
	void readingMappingsFromCacheFile(File cachedFile);

	@LogMessage(level = WARN)
	@Message(id = 213003, value = "I/O reported cached file could not be found: [%s]: %s")
	void cacheFileNotFound(String path, FileNotFoundException error);

	@LogMessage(level = INFO)
	@Message(id = 213004, value = "Omitting cached file [%s] as the mapping file is newer")
	void cacheFileObsolete(File cachedFile);

	@LogMessage(level = WARN)
	@Message(id = 213005, value = "Could not deserialize cache file [%s]: %s")
	void unableToDeserializeCacheFile(String path, SerializationException error);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "In resolveEntity(%s, %s, %s, %s)")
	void resolvingXmlEntity(String publicID, String systemID, String baseURI, String namespace);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Recognized 'classpath:' identifier; attempting to resolve on classpath [%s]")
	void resolvingClasspathIdentifier(String systemID);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resolved [%s] on classpath")
	void resolvedOnClasspath(String systemID);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Unable to resolve [%s] on classpath")
	void unableToResolveOnClasspath(String systemID);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Interpreting namespace: %s")
	void interpretingNamespace(String namespace);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Performing JAXB binding of orm.xml document: %s")
	void bindingOrmXmlDocument(String origin);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Problem closing schema stream [%s]")
	void unableToCloseSchemaStream(String details);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Unable to close StAX reader")
	void unableToCloseStaxReader(@Cause Throwable e);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Unable to close InputStream")
	void unableToCloseInputStream(@Cause IOException ioe);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Writing cache file for: %s to: %s")
	void writingCacheFile(String xmlPath, String serPath);

	@LogMessage(level = WARN)
	@Message(id = 213006, value = "I/O reported error writing cached file: [%s]: %s")
	void unableToWriteCacheFile(String path, String message);

	@LogMessage(level = WARN)
	@Message(id = 213007, value = "Could not update cached file timestamp: [%s]")
	void unableToUpdateCacheFileTimestamp(String path);
}
