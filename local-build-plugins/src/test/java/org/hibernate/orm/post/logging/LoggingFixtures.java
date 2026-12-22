package org.hibernate.orm.post.logging;

import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

/// Compiled declarations read back by `LoggingModelReaderTests`.
///
/// @author Steve Ebersole
public final class LoggingFixtures {
	private LoggingFixtures() {
	}

	@SubSystemLogging(name = Group.NAME, description = "A grouping category")
	@MessageIdBlock(min = 730000, max = 739999)
	public interface Group {
		String NAME = SubSystemLogging.BASE + ".fixture";
	}

	@SubSystemLogging(name = Typed.NAME, description = "A typed category")
	@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
	@MessageIdBlock(min = 731000, max = 731999)
	@ValidIdRange(min = 731001, max = 731099)
	public interface Typed {
		String NAME = SubSystemLogging.BASE + ".fixture.typed";

		@LogMessage
		@Message(id = 731001, value = "Numbered %s")
		void numbered(String value);

		@LogMessage
		@Message(id = Message.INHERIT, value = "Numbered %s %s")
		void numbered(String value, String other);

		@LogMessage
		@Message(id = Message.NONE, value = "Unnumbered")
		void unnumbered();

		@LogMessage
		@Message("Omitted")
		void omitted();

		@Deprecated
		@LogMessage
		@Message(id = 731002, value = "Retired")
		void retired();
	}

	@SubSystemLogging(
			name = Plain.NAME,
			description = "A plain category",
			usage = "Enable TRACE",
			related = Typed.NAME
	)
	public interface Plain {
		String NAME = SubSystemLogging.BASE + ".fixture.plain";
	}
}
