package org.hibernate.boot.archive.internal;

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
import java.net.URISyntaxException;
import java.net.URL;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Archive URL resolution and file checks.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 216100, max = 216199)
@ValidIdRange(min = 216101, max = 216199)
@SubSystemLogging(
		name = ArchiveLogging.NAME,
		description = "Archive URL resolution and file checks"
)
@Internal
public interface ArchiveLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".boot.scan.archive";

	ArchiveLogging ARCHIVE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			ArchiveLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "JAR URL from URL Entry: %s >> %s")
	void jarUrlFromEntry(String url, String jarUrl);

	@LogMessage(level = WARN)
	@Message(id = 216101, value = "File or directory named by URL [%s] did not exist.  URL will be ignored")
	void archivePathNotFound(URL url);

	@LogMessage(level = WARN)
	@Message(
			id = 216102,
			value = "Expecting resource named by URL [%s] to be a directory, but it was not.  URL will be ignored"
	)
	void archivePathNotDirectory(URL url);

	@LogMessage(level = WARN)
	@Message(id = 216103, value = "Malformed URL: %s")
	void malformedUrl(URL jarUrl, @Cause URISyntaxException e);

	@LogMessage(level = WARN)
	@Message(id = 216104, value = "File or directory named by URL [%s] could not be found.  URL will be ignored")
	void unableToFindFileByUrl(URL url, @Cause Exception e);
}
