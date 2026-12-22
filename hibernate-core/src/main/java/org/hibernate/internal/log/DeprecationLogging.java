package org.hibernate.internal.log;

import org.hibernate.Internal;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.annotation.Annotation;
import java.lang.invoke.MethodHandles;
import java.util.List;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.INHERIT;

/// Use of deprecated settings, mappings, hints and other features.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 850000, max = 854999)
@ValidIdRange(min = 850001, max = 850099)
@SubSystemLogging(
		name = DeprecationLogging.NAME,
		description = "Use of deprecated settings, mappings, hints and other features"
)
@Internal
public interface DeprecationLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".deprecation";

	DeprecationLogging DEPRECATION_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			DeprecationLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(
			id = 850001,
			value = "%s does not need to be specified explicitly using 'hibernate.dialect' (remove the property setting and it will be selected by default)"
	)
	void automaticDialectSelectionAvailable(String dialect);

	@LogMessage(level = WARN)
	@Message(id = 850002, value = "Encountered use of deprecated annotation [%s] at %s.")
	void deprecatedAnnotation(Class<? extends Annotation> annotationType, String locationDescription);

	@LogMessage(level = WARN)
	@Message(
			id = 850003,
			value = "The support for passing arrays to array_contains() is deprecated and will be removed. Use array_includes() instead."
	)
	void deprecatedArrayContainsWithArray();

	@LogMessage(level = WARN)
	@Message(id = 850004, value = "%s has been deprecated")
	void deprecatedDialect(String dialect);

	@LogMessage(level = WARN)
	@Message(id = INHERIT, value = "%s has been deprecated; use %s instead")
	void deprecatedDialect(String dialect, String replacement);

	@LogMessage(level = WARN)
	@Message(
			id = 850005,
			value = "Hibernate-envers is considered deprecated in favor of @Temporal and @Audited in hibernate-core."
	)
	void deprecatedEnvers();

	@LogMessage(level = WARN)
	@Message(id = 850006, value = "Encountered deprecated hint [%s]")
	void deprecatedHint(String deprecatedHint);

	@LogMessage(level = WARN)
	@Message(id = INHERIT, value = "Encountered deprecated hint [%s], use [%s] instead")
	void deprecatedHint(String deprecatedHint, String replacementHint);

	@LogMessage(level = WARN)
	@Message(
			id = 850007,
			value = "Implicit naming strategy '%s' is deprecated for removal. Use StandardImplicitNamingStrategy, ImplicitNamingStrategyJpaCompliantImpl, or a custom ImplicitNamingStrategy; verify mapping names before switching strategies."
	)
	void deprecatedImplicitNamingStrategy(String strategyClass);

	@LogMessage(level = WARN)
	@Message(
			id = 850008,
			value = "Encountered deprecated value for JtaPlatform setting [%s]: [%s]; use a non-deprecated value among %s instead"
	)
	void deprecatedJtaPlatformSetting(String settingName, String deprecatedValue, List<String> replacements);

	@LogMessage(level = WARN)
	@Message(
			id = 850009,
			value = "Deprecated syntax when using @NamedEntityGraph: 'Type: attr1, attr2' is deprecated. Specify the root entity using the 'root' attribute instead of prefixing the graph with the entity type."
	)
	void deprecatedNamedEntityGraphTypePrefix();

	@LogMessage(level = WARN)
	@Message(
			id = 850010,
			value = "Attempted to specify unsupported NamingStrategy via Ant task argument. NamingStrategy has been removed in favor of the split ImplicitNamingStrategy and PhysicalNamingStrategy."
	)
	void deprecatedNamingStrategyAntArgument();

	@LogMessage(level = WARN)
	@Message(
			id = 850011,
			value = "Attempted to specify unsupported NamingStrategy via command-line argument [--naming]. NamingStrategy has been removed in favor of the split ImplicitNamingStrategy and PhysicalNamingStrategy; use [--implicit-naming] or [--physical-naming], respectively, instead."
	)
	void deprecatedNamingStrategyCommandLineArgument();

	@LogMessage(level = WARN)
	@Message(
			id = 850012,
			value = "The native query colon escaping used for the [%s] operator is deprecated and will be removed. Use [%s] instead."
	)
	void deprecatedNativeQueryColonEscaping(String oldOperator, String newOperator);

	@LogMessage(level = WARN)
	@Message(
			id = 850013,
			value = "--drop or --create was used; prefer --action=none|create|drop|drop-and-create instead"
	)
	void deprecatedSchemaExportActionArguments();

	@LogMessage(level = WARN)
	@Message(id = 850014, value = "--text or --quiet was used; prefer --target=none|(stdout|database|script)*")
	void deprecatedSchemaToolTargetArguments();

	@LogMessage(level = WARN)
	@Message(id = 850015, value = "Encountered deprecated setting [%s]")
	void deprecatedSetting(String settingName);

	@LogMessage(level = WARN)
	@Message(id = INHERIT, value = "Encountered deprecated setting [%s], use [%s] instead")
	void deprecatedSetting(String oldSettingName, String newSettingName);

	@LogMessage(level = WARN)
	@Message(id = 850016, value = "The [%s] configuration is deprecated and will be removed.")
	void deprecatedSettingForRemoval(String settingName);

	@LogMessage(level = WARN)
	@Message(
			id = INHERIT,
			value = "The [%s] configuration is deprecated and will be removed. Set the value to [%s] to get rid of this warning"
	)
	void deprecatedSettingForRemoval(String settingName, String defaultValue);

	@LogMessage(level = WARN)
	@Message(
			id = 850017,
			value = "Found use of deprecated transaction factory setting [%s]; use the new TransactionCoordinatorBuilder settings [%s] instead"
	)
	void deprecatedTransactionFactorySetting(String legacySettingName, String updatedSettingName);
}
