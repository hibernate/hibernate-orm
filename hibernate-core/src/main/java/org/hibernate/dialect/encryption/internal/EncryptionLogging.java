package org.hibernate.dialect.encryption.internal;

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

import static org.jboss.logging.Logger.Level.WARN;

/// Verification of database settings for encrypted attributes.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 440000, max = 444999)
@ValidIdRange(min = 440001, max = 440099)
@SubSystemLogging(
		name = EncryptionLogging.NAME,
		description = "Verification of database settings for encrypted attributes"
)
@Internal
public interface EncryptionLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".encryption";

	EncryptionLogging ENCRYPTION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			EncryptionLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 440001, value = "Could not verify database settings for @Encrypted")
	void unableToVerifyEncryptionSettings(@Cause Exception cause);

	@LogMessage(level = WARN)
	@Message(id = 440002, value = "Could not verify Oracle bind logging for @Encrypted. Check access to %s.")
	void unableToVerifyOracleBindLogging(String view);
}
