package org.hibernate.orm.post;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/// The logging declarations found in one or more compiled modules: categories,
/// message id reservations and message methods.
///
/// Built from a Jandex index by [LoggingModelReader] and checked by
/// [LoggingValidator].
///
/// @author Steve Ebersole
public final class LoggingModel {
	/// `Message.NONE` - the message is explicitly not numbered.
	public static final int NONE = 0;
	/// `Message.INHERIT` - the id comes from another overload of the same method.
	public static final int INHERIT = -1;

	private final List<Declaration> declarations;

	public LoggingModel(List<Declaration> declarations) {
		this.declarations = Collections.unmodifiableList( new ArrayList<>( declarations ) );
	}

	public List<Declaration> getDeclarations() {
		return declarations;
	}

	public boolean isEmpty() {
		return declarations.isEmpty();
	}

	/// An inclusive range of message ids.
	public static final class Range {
		private final int min;
		private final int max;

		public Range(int min, int max) {
			this.min = min;
			this.max = max;
		}

		public int getMin() {
			return min;
		}

		public int getMax() {
			return max;
		}

		public boolean contains(int id) {
			return id >= min && id <= max;
		}

		public boolean contains(Range other) {
			return other.min >= min && other.max <= max;
		}

		public boolean overlaps(Range other) {
			return other.min <= max && other.max >= min;
		}

		@Override
		public String toString() {
			return min + "-" + max;
		}
	}

	/// A method annotated with `@Message`.
	public static final class Message {
		private final String methodName;
		private final String signature;
		private final Integer id;
		private final boolean retired;

		/// @param id the declared id, or `null` when the `id` member was omitted
		public Message(String methodName, String signature, Integer id) {
			this( methodName, signature, id, false );
		}

		/// @param id the declared id, or `null` when the `id` member was omitted
		/// @param retired whether the method is deprecated, and so no longer emitted
		public Message(String methodName, String signature, Integer id, boolean retired) {
			this.methodName = methodName;
			this.signature = signature;
			this.id = id;
			this.retired = retired;
		}

		public String getMethodName() {
			return methodName;
		}

		public String getSignature() {
			return signature;
		}

		public Integer getId() {
			return id;
		}

		public boolean isNumbered() {
			return id != null && id > 0;
		}

		public boolean isRetired() {
			return retired;
		}
	}

	/// A type carrying logging metadata.
	public static final class Declaration {
		private final String artifact;
		private final String typeName;
		private final String category;
		private final String description;
		private final String projectCode;
		private final Range block;
		private final List<Range> directRanges;
		private final List<Message> messages;
		private final String usage;
		private final List<String> related;

		/// A declaration without usage guidance or related categories.
		public Declaration(
				String artifact,
				String typeName,
				String category,
				String description,
				String projectCode,
				Range block,
				List<Range> directRanges,
				List<Message> messages) {
			this( artifact, typeName, category, description, projectCode, block, directRanges, messages, null, List.of() );
		}

		/// @param artifact the module which declares the type
		/// @param category the `@SubSystemLogging` name, or `null` when absent
		/// @param description the `@SubSystemLogging` description, or `null` when absent
		/// @param projectCode the `@MessageLogger` project code, or `null` when the type is not a message logger
		/// @param block the `@MessageIdBlock`, or `null` when absent
		/// @param directRanges the `@ValidIdRange` declarations
		/// @param usage the `@SubSystemLogging` usage guidance, or `null` when none is given
		/// @param related the `@SubSystemLogging` related categories
		public Declaration(
				String artifact,
				String typeName,
				String category,
				String description,
				String projectCode,
				Range block,
				List<Range> directRanges,
				List<Message> messages,
				String usage,
				List<String> related) {
			this.usage = usage == null || usage.isBlank() ? null : usage;
			this.related = Collections.unmodifiableList( new ArrayList<>( related ) );
			this.artifact = artifact;
			this.typeName = typeName;
			this.category = category;
			this.description = description;
			this.projectCode = projectCode;
			this.block = block;
			this.directRanges = Collections.unmodifiableList( new ArrayList<>( directRanges ) );
			this.messages = Collections.unmodifiableList( new ArrayList<>( messages ) );
		}

		public String getArtifact() {
			return artifact;
		}

		public String getTypeName() {
			return typeName;
		}

		public String getCategory() {
			return category;
		}

		public String getDescription() {
			return description;
		}

		public String getProjectCode() {
			return projectCode;
		}

		public boolean isMessageLogger() {
			return projectCode != null;
		}

		public Range getBlock() {
			return block;
		}

		public List<Range> getDirectRanges() {
			return directRanges;
		}

		public List<Message> getMessages() {
			return messages;
		}

		/// The usage guidance, or `null` when none is given.
		public String getUsage() {
			return usage;
		}

		public List<String> getRelated() {
			return related;
		}

		/// The type and its module, for diagnostics.
		public String describe() {
			return typeName + " (" + artifact + ")";
		}
	}
}
