package org.hibernate.tool.hbm2ddl;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Function;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.boot.pipeline.internal.MetadataBuildingHelper;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.boot.registry.classloading.spi.ClassLoaderService;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.jpa.HibernatePersistenceProvider;
import org.hibernate.boot.pipeline.internal.BootstrapPipeline;
import org.hibernate.boot.pipeline.internal.MappingResolutionResult;
import org.hibernate.boot.pipeline.internal.source.PersistenceUnitSources;
import static org.hibernate.jpa.boot.spi.ProviderChecker.isProvider;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.tool.schema.SourceType;
import org.hibernate.tool.schema.TargetType;
import org.hibernate.tool.schema.internal.ExceptionHandlerCollectingImpl;
import org.hibernate.tool.schema.internal.ExceptionHandlerHaltImpl;
import org.hibernate.tool.schema.internal.Helper;
import org.hibernate.tool.schema.internal.SchemaCreatorImpl;
import org.hibernate.tool.schema.spi.ContributableMatcher;
import org.hibernate.tool.schema.spi.ExceptionHandler;
import org.hibernate.tool.schema.spi.ExecutionOptions;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.hibernate.tool.schema.spi.SchemaManagementTool;
import org.hibernate.tool.schema.spi.SchemaManagementToolCoordinator;
import org.hibernate.tool.schema.spi.ScriptSourceInput;
import org.hibernate.tool.schema.spi.ScriptTargetOutput;
import org.hibernate.tool.schema.spi.SourceDescriptor;
import org.hibernate.tool.schema.spi.TargetDescriptor;

import static org.hibernate.internal.log.DeprecationLogging.DEPRECATION_LOGGER;
import static org.hibernate.tool.schema.internal.SchemaExportLogging.SCHEMA_EXPORT_LOGGER;

/**
 * Command-line tool for exporting a database schema and rotating encryption keys.
 * Use {@code --unit=name} to obtain mappings and settings from a persistence unit
 * in {@code META-INF/persistence.xml}. Settings in {@code --properties=file}
 * override those of the persistence unit.
 *
 * @author Daniel Bradby
 * @author Gavin King
 * @author Steve Ebersole
 */
public class SchemaExport {

	public enum Type {
		CREATE( Action.CREATE ),
		DROP( Action.DROP ),
		NONE( Action.NONE ),
		BOTH( Action.BOTH );

		private final Action actionReplacement;

		Type(Action actionReplacement) {
			this.actionReplacement = actionReplacement;
		}

		public boolean doCreate() {
			return actionReplacement.doCreate();
		}

		public boolean doDrop() {
			return actionReplacement.doDrop();
		}
	}

	public enum Action {
		/**
		 * None - duh :P
		 */
		NONE,
		/**
		 * Create only
		 */
		CREATE,
		/**
		 * Drop only
		 */
		DROP,
		/**
		 * Drop and then create
		 */
		BOTH,
		/** Prepare the schema before deploying both keys. */
		BEGIN_KEY_ROTATION,
		/** Re-encrypt existing encrypted columns in the database. */
		EXECUTE_KEY_ROTATION,
		/** Optionally remove temporary objects after retiring the old key. */
		END_KEY_ROTATION;

		private boolean isKeyRotation() {
			return switch ( this ) {
				case CREATE, DROP, BOTH, NONE -> false;
				default -> true;
			};
		}

		public boolean doCreate() {
			return this == BOTH || this == CREATE;
		}

		public boolean doDrop() {
			return this == BOTH || this == DROP;
		}

		private static Action interpret(boolean justDrop, boolean justCreate) {
			if ( justDrop ) {
				return Action.DROP;
			}
			else if ( justCreate ) {
				return Action.CREATE;
			}
			else {
				return Action.BOTH;
			}
		}

		public static Action parseCommandLineOption(String actionText) {
			for ( var action : values() ) {
				if ( action.isKeyRotation() && action.name().equalsIgnoreCase( actionText.replace( '-', '_' ) ) ) {
					return action;
				}
			}
			if ( actionText.equalsIgnoreCase( "create" ) ) {
				return CREATE;
			}
			else if ( actionText.equalsIgnoreCase( "drop" ) ) {
				return DROP;
			}
			else if ( actionText.equalsIgnoreCase( "drop-and-create" ) ) {
				return BOTH;
			}
			else {
				return NONE;
			}
		}
	}

	boolean append = true;
	boolean haltOnError = false;
	boolean format = false;
	boolean manageNamespaces = false;
	String delimiter = null;

	String outputFile = null;

	private String importFiles;
	private String tenantIdentifier;

	private final List<Exception> exceptions = new ArrayList<>();


	/**
	 * For generating a export script file, this is the file which will be written.
	 *
	 * @param filename The name of the file to which to write the export script.
	 *
	 * @return this
	 */
	public SchemaExport setOutputFile(String filename) {
		outputFile = filename;
		return this;
	}

	/**
	 * For generating a export script file, by default the content will be appended at the begin or end of the file.
	 *
	 * The sql will be written at the beginning of the file rather append to the end.
	 *
	 * @return this
	 */
	public SchemaExport setOverrideOutputFileContent() {
		append = false;
		return this;
	}

	/**
	 * Comma-separated list of resource names to use for database init commands on create.
	 *
	 * @param importFiles The comma-separated list of init file resources names
	 *
	 * @return this
	 */
	public SchemaExport setImportFiles(String importFiles) {
		this.importFiles = importFiles;
		return this;
	}

	/**
	 * Set the end of statement delimiter
	 *
	 * @param delimiter The delimiter
	 *
	 * @return this
	 */
	public SchemaExport setDelimiter(String delimiter) {
		this.delimiter = delimiter;
		return this;
	}

	/**
	 * Should we format the sql strings?
	 *
	 * @param format Should we format SQL strings
	 *
	 * @return this
	 */
	public SchemaExport setFormat(boolean format) {
		this.format = format;
		return this;
	}

	/**
	 * Should we stop once an error occurs?
	 *
	 * @param haltOnError True if export should stop after error.
	 *
	 * @return this
	 */
	public SchemaExport setHaltOnError(boolean haltOnError) {
		this.haltOnError = haltOnError;
		return this;
	}

	public SchemaExport setManageNamespaces(boolean manageNamespaces) {
		this.manageNamespaces = manageNamespaces;
		return this;
	}

	public void drop(EnumSet<TargetType> targetTypes, Metadata metadata) {
		execute( targetTypes, Action.DROP, metadata );
	}

	public void create(EnumSet<TargetType> targetTypes, Metadata metadata) {
		execute( targetTypes, Action.BOTH, metadata );
	}

	public void createOnly(EnumSet<TargetType> targetTypes, Metadata metadata) {
		execute( targetTypes, Action.CREATE, metadata );
	}

	/**
	 * Select the tenant for a key rotation.
	 */
	public SchemaExport setTenantIdentifier(String tenantIdentifier) {
		this.tenantIdentifier = tenantIdentifier;
		return this;
	}

	/**
	 * Create the coordination table and any temporary columns before deploying both keys.
	 * No encryption keys or key versions are required.
	 */
	public void beginKeyRotation(EnumSet<TargetType> targetTypes, Metadata metadata) {
		execute( targetTypes, Action.BEGIN_KEY_ROTATION, metadata );
	}

	/**
	 * Re-encrypt existing values and wait for the last batch to complete.
	 * Only the database target is supported.
	 */
	public void executeKeyRotation(EnumSet<TargetType> targetTypes, Metadata metadata) {
		execute( targetTypes, Action.EXECUTE_KEY_ROTATION, metadata );
	}

	/** Optionally remove temporary schema objects after every writer has retired the old key. */
	public void endKeyRotation(EnumSet<TargetType> targetTypes, Metadata metadata) {
		execute( targetTypes, Action.END_KEY_ROTATION, metadata );
	}

	public void execute(EnumSet<TargetType> targetTypes, Action action, Metadata metadata) {
		execute( targetTypes, action, metadata, ( (MetadataImplementor) metadata ).getMappingResolutionOptions().getServiceRegistry() );
	}

	public void execute(EnumSet<TargetType> targetTypes, Action action, Metadata metadata, ServiceRegistry serviceRegistry) {
		if ( action.isKeyRotation() ) {
			checkDatabaseTarget( targetTypes );
		}
		if ( action == Action.NONE ) {
			SCHEMA_EXPORT_LOGGER.skippingSchemaExportWithNoAction();
			return;
		}

		if ( targetTypes.isEmpty() ) {
			SCHEMA_EXPORT_LOGGER.skippingSchemaExportWithNoTargets();
			return;
		}

		exceptions.clear();

		SCHEMA_EXPORT_LOGGER.runningSchemaExport();

		final TargetDescriptor targetDescriptor = buildTargetDescriptor(
				targetTypes,
				outputFile,
				append,
				serviceRegistry
		);

		doExecution( action, needsJdbcConnection( targetTypes ), metadata, serviceRegistry, targetDescriptor );
	}

	public void doExecution(
			Action action,
			boolean needsJdbc,
			Metadata metadata,
			ServiceRegistry serviceRegistry,
			TargetDescriptor targetDescriptor) {
		Map<String,Object> config =
				new HashMap<>( serviceRegistry.requireService( ConfigurationService.class ).getSettings() );
		config.put( AvailableSettings.HBM2DDL_DELIMITER, delimiter );
		config.put( AvailableSettings.FORMAT_SQL, format );
		config.put( AvailableSettings.HBM2DDL_IMPORT_FILES, importFiles );
		if ( action.isKeyRotation() && tenantIdentifier != null ) {
			config.put( AvailableSettings.HBM2DDL_KEY_UPGRADE_TENANT, tenantIdentifier );
		}

		final SchemaManagementTool tool = serviceRegistry.requireService( SchemaManagementTool.class );

		final ExceptionHandler exceptionHandler = haltOnError
				? ExceptionHandlerHaltImpl.INSTANCE
				: new ExceptionHandlerCollectingImpl();
		final ExecutionOptions executionOptions = SchemaManagementToolCoordinator.buildExecutionOptions(
				config,
				exceptionHandler
		);

		final SourceDescriptor sourceDescriptor = new SourceDescriptor() {
			@Override
			public SourceType getSourceType() {
				return SourceType.METADATA;
			}

			@Override
			public ScriptSourceInput getScriptSourceInput() {
				return null;
			}
		};

		try {
			if ( action.isKeyRotation() ) {
				checkDatabaseTarget( targetDescriptor.getTargetTypes() );
				tool.getEncryptionKeyRotator( config ).doRotation(
						org.hibernate.tool.schema.Action.valueOf( action.name() ),
						metadata,
						executionOptions,
						ContributableMatcher.ALL,
						targetDescriptor
				);
			}

			if ( action.doDrop() ) {
				tool.getSchemaDropper( config ).doDrop(
						metadata,
						executionOptions,
						ContributableMatcher.ALL,
						sourceDescriptor,
						targetDescriptor
				);
			}

			if ( action.doCreate() ) {
				tool.getSchemaCreator( config ).doCreation(
						metadata,
						executionOptions,
						ContributableMatcher.ALL,
						sourceDescriptor,
						targetDescriptor
				);
			}
		}
		finally {
			if ( exceptionHandler instanceof ExceptionHandlerCollectingImpl handler ) {
				exceptions.addAll( handler.getExceptions() );
			}
		}
	}

	private boolean needsJdbcConnection(EnumSet<TargetType> targetTypes) {
		return targetTypes.contains( TargetType.DATABASE );
	}

	public static TargetDescriptor buildTargetDescriptor(
			EnumSet<TargetType> targetTypes,
			String outputFile,
			ServiceRegistry serviceRegistry) {
		return buildTargetDescriptor( targetTypes, outputFile, true, serviceRegistry );
	}

	public static TargetDescriptor buildTargetDescriptor(
			EnumSet<TargetType> targetTypes,
			String outputFile,
			boolean append,
			ServiceRegistry serviceRegistry) {
		final ScriptTargetOutput scriptTarget;
		if ( targetTypes.contains( TargetType.SCRIPT ) ) {
			if ( outputFile == null ) {
				throw new SchemaManagementException( "Writing to script was requested, but no script file was specified" );
			}
			scriptTarget = Helper.interpretScriptTargetSetting(
					outputFile,
					serviceRegistry.getService( ClassLoaderService.class ),
					(String) serviceRegistry.requireService( ConfigurationService.class )
							.getSettings().get( AvailableSettings.HBM2DDL_CHARSET_NAME ),
					append
			);
		}
		else {
			scriptTarget = null;
		}

		return new TargetDescriptorImpl( targetTypes, scriptTarget );
	}

	/**
	 * For testing use
	 */
	public void perform(Action action, Metadata metadata, ScriptTargetOutput target) {
		doExecution(
				action,
				false,
				metadata,
				( (MetadataImplementor) metadata ).getMappingResolutionOptions().getServiceRegistry(),
				new TargetDescriptorImpl( EnumSet.of( TargetType.SCRIPT ), target )
		);
	}

	private static void checkDatabaseTarget(EnumSet<TargetType> targets) {
		if ( !targets.equals( EnumSet.of( TargetType.DATABASE ) ) ) {
			throw new SchemaManagementException( "Key rotation requires the database target alone" );
		}
	}

	public static void main(String[] args) {
		final var commandLineArgs = CommandLineArgs.parseCommandLineArgs( args );
		try {
			execute( commandLineArgs );
		}
		catch (Exception e) {
			if ( commandLineArgs.action.isKeyRotation() ) {
				throw new SchemaManagementException( "Could not rotate encryption keys", e );
			}
			if ( commandLineArgs.persistenceUnit != null ) {
				throw new SchemaManagementException( "Could not export schema for persistence unit '"
						+ commandLineArgs.persistenceUnit + "'", e );
			}
			SCHEMA_EXPORT_LOGGER.unableToRunSchemaExport( e );
		}
	}

	private static void execute(CommandLineArgs commandLineArgs) throws IOException {
		withMetadata( commandLineArgs, metadata -> {
			metadata.orderColumns( false );
			metadata.validate();

			new SchemaExport()
					.setTenantIdentifier( commandLineArgs.tenantIdentifier )
					.setHaltOnError( commandLineArgs.halt )
					.setOutputFile( commandLineArgs.outputFile )
					.setDelimiter( commandLineArgs.delimiter )
					.setFormat( commandLineArgs.format )
					.setManageNamespaces( commandLineArgs.manageNamespaces )
					.setImportFiles( commandLineArgs.importFile )
					.execute( commandLineArgs.targetTypes, commandLineArgs.action, metadata );
			return null;
		} );
	}

	private static <T> T withMetadata(
			CommandLineArgs args,
			Function<MetadataImplementor, T> work
	) throws IOException {
		final var properties = new Properties();
		if ( args.propertiesFile != null ) {
			try ( var input = new FileInputStream( args.propertiesFile ) ) {
				properties.load( input );
			}
		}

		if ( args.persistenceUnit != null ) {
			if ( args.implicitNamingStrategyImplName != null ) {
				properties.setProperty( AvailableSettings.IMPLICIT_NAMING_STRATEGY, args.implicitNamingStrategyImplName );
			}
			if ( args.physicalNamingStrategyImplName != null ) {
				properties.setProperty( AvailableSettings.PHYSICAL_NAMING_STRATEGY, args.physicalNamingStrategyImplName );
			}
			try ( var unit = new PersistenceUnitBootstrap( args.persistenceUnit, properties ) ) {
				return work.apply( unit.metadata() );
			}
		}

		if ( args.implicitNamingStrategyImplName != null ) {
			properties.setProperty( MappingSettings.IMPLICIT_NAMING_STRATEGY, args.implicitNamingStrategyImplName );
		}
		if ( args.physicalNamingStrategyImplName != null ) {
			properties.setProperty( MappingSettings.PHYSICAL_NAMING_STRATEGY, args.physicalNamingStrategyImplName );
		}

		final var builder = new StandardServiceRegistryBuilder();
		if ( args.cfgXmlFile != null ) {
			throw new UnsupportedOperationException(
					"Legacy hibernate.cfg.xml bootstrap is no longer supported; use --properties and mapping files"
			);
		}
		try ( var registry = builder.applySettings( properties ).build() ) {
			return work.apply( buildMetadata( args, registry ) );
		}
	}

	// Obtain the persistence unit's mappings without building a factory or
	// triggering any schema actions configured for application startup.
	static final class PersistenceUnitBootstrap extends HibernatePersistenceProvider implements AutoCloseable {
		private final MappingResolutionResult result;

		PersistenceUnitBootstrap(String name, Properties properties) {
			final var units = locatePersistenceUnits( properties, null, null );
			if ( name == null && units.size() > 1 ) {
				throw new SchemaManagementException( "No name provided and multiple persistence units found" );
			}
			final var unit = units.stream()
					.filter( candidate -> name == null || name.equals( candidate.getName() ) )
					.filter( candidate -> isProvider( candidate, properties ) )
					.findFirst()
					.orElseThrow( () -> new SchemaManagementException( "Unknown Hibernate persistence unit: " + name ) );
			result = BootstrapPipeline.resolveMetadata( PersistenceUnitSources.standalone( unit ), properties );
		}

		MetadataImplementor metadata() {
			return result.metadata();
		}

		@Override
		public void close() {
			result.close();
		}
	}

	private static MetadataImplementor buildMetadata(
			CommandLineArgs parsedArgs,
			StandardServiceRegistry serviceRegistry) {
		final MappingSources mappingSources = new MappingSources();

		for ( String filename : parsedArgs.mappingFiles ) {
			mappingSources.addMappingFile( new File( filename ) );
		}

		for ( var className : parsedArgs.annotatedClasses ) {
			mappingSources.addManagedClassName( className );
		}

		return MetadataBuildingHelper.buildMetadata( serviceRegistry, mappingSources );
	}

	/**
	 * Intended for test usage only.  Builds a Metadata using the same algorithm  as
	 * {@link #main}
	 *
	 * @param args The "command line args"
	 *
	 * @return The built Metadata
	 *
	 * @throws Exception Problems building the Metadata
	 */
	public static MetadataImplementor buildMetadataFromMainArgs(String[] args) throws Exception {
		return withMetadata( CommandLineArgs.parseCommandLineArgs( args ), Function.identity() );
	}

	/**
	 * Returns a List of all Exceptions which occurred during the export.
	 *
	 * @return A List containing the Exceptions occurred during the export
	 */
	public List getExceptions() {
		return exceptions;
	}

	private static class CommandLineArgs {
		EnumSet<TargetType> targetTypes;
		Action action;

		boolean halt = false;
		boolean format = false;

		boolean manageNamespaces = false;

		String delimiter = null;

		String outputFile = null;
		String importFile = SchemaCreatorImpl.DEFAULT_IMPORT_FILE;

		String propertiesFile = null;
		String cfgXmlFile = null;
		String implicitNamingStrategyImplName = null;
		String physicalNamingStrategyImplName = null;

		List<String> mappingFiles = new ArrayList<>();
		List<String> jarFiles = new ArrayList<>();
		List<String> annotatedClasses = new ArrayList<>();
		String tenantIdentifier;
		String persistenceUnit;

		public static CommandLineArgs parseCommandLineArgs(String[] args) {
			String targetText = null;
			boolean script = true;
			boolean export = true;

			String actionText = null;
			boolean drop = false;
			boolean create = false;

			CommandLineArgs parsedArgs = new CommandLineArgs();

			for ( String arg : args ) {
				if ( arg.startsWith( "--" ) ) {
					if ( arg.equals( "--quiet" ) ) {
						script = false;
					}
					else if ( arg.equals( "--text" ) ) {
						export = false;
					}
					else if ( arg.equals( "--drop" ) ) {
						drop = true;
					}
					else if ( arg.equals( "--create" ) ) {
						create = true;
					}
					else if ( arg.startsWith( "--tenant=" ) ) {
						parsedArgs.tenantIdentifier = arg.substring( 9 );
					}
					else if ( arg.equals( "--unit" ) || arg.startsWith( "--unit=" ) ) {
						if ( parsedArgs.persistenceUnit != null ) {
							throw new IllegalArgumentException( "Specify --unit only once" );
						}
						final var name = arg.equals( "--unit" ) ? "" : arg.substring( "--unit=".length() );
						if ( name.isBlank() ) {
							throw new IllegalArgumentException( "Specify a persistence unit name with --unit=<name>" );
						}
						parsedArgs.persistenceUnit = name;
					}
					else if ( arg.startsWith( "--class=" ) ) {
						parsedArgs.annotatedClasses.add( arg.substring( 8 ) );
					}
					else if ( arg.startsWith( "--action=" ) ) {
						actionText = arg.substring( 9 );
					}
					else if ( arg.startsWith( "--target=" ) ) {
						targetText = arg.substring( 9 );
					}
					else if ( arg.equals( "--schemas" ) ) {
						parsedArgs.manageNamespaces = true;
					}
					else if ( arg.equals( "--haltonerror" ) ) {
						parsedArgs.halt = true;
					}
					else if ( arg.startsWith( "--output=" ) ) {
						parsedArgs.outputFile = arg.substring( 9 );
					}
					else if ( arg.startsWith( "--import=" ) ) {
						parsedArgs.importFile = arg.substring( 9 );
					}
					else if ( arg.startsWith( "--properties=" ) ) {
						parsedArgs.propertiesFile = arg.substring( 13 );
					}
					else if ( arg.equals( "--format" ) ) {
						parsedArgs.format = true;
					}
					else if ( arg.startsWith( "--delimiter=" ) ) {
						parsedArgs.delimiter = arg.substring( 12 );
					}
					else if ( arg.startsWith( "--config=" ) ) {
						parsedArgs.cfgXmlFile = arg.substring( 9 );
					}
					else if ( arg.startsWith( "--naming=" ) ) {
						DEPRECATION_LOGGER.deprecatedNamingStrategyCommandLineArgument();
					}
					else if ( arg.startsWith( "--implicit-naming=" ) ) {
						parsedArgs.implicitNamingStrategyImplName = arg.substring( 18 );
					}
					else if ( arg.startsWith( "--physical-naming=" ) ) {
						parsedArgs.physicalNamingStrategyImplName = arg.substring( 18 );
					}
				}
				else {
					if ( arg.endsWith( ".jar" ) ) {
						throw new IllegalArgumentException(
								"Jar file mapping discovery is no longer supported: " + arg
						);
					}
					else {
						parsedArgs.mappingFiles.add( arg );
					}
				}
			}

			if ( parsedArgs.persistenceUnit != null
					&& ( parsedArgs.cfgXmlFile != null || !parsedArgs.annotatedClasses.isEmpty()
							|| !parsedArgs.mappingFiles.isEmpty() || !parsedArgs.jarFiles.isEmpty() ) ) {
				throw new IllegalArgumentException( "Cannot combine --unit with --config, --class, mapping files or jars" );
			}

			if ( actionText == null ) {
				parsedArgs.action = Action.interpret( drop, create );
			}
			else {
				if ( drop || create ) {
					DEPRECATION_LOGGER.deprecatedSchemaExportActionArguments();
				}
				parsedArgs.action = Action.parseCommandLineOption( actionText );
			}

			if ( parsedArgs.action.isKeyRotation() && targetText == null && export && parsedArgs.outputFile == null ) {
				parsedArgs.targetTypes = EnumSet.of( TargetType.DATABASE );
			}
			else if ( targetText == null ) {
				parsedArgs.targetTypes = TargetTypeHelper.parseLegacyCommandLineOptions( script, export, parsedArgs.outputFile );
			}
			else {
				if ( !script || !export ) {
					DEPRECATION_LOGGER.deprecatedSchemaToolTargetArguments();
				}
				parsedArgs.targetTypes = TargetTypeHelper.parseCommandLineOptions( targetText );
			}

			return parsedArgs;
		}
	}

	private static class TargetDescriptorImpl implements TargetDescriptor {
		private final EnumSet<TargetType> targetTypes;
		private final ScriptTargetOutput scriptTarget;

		public TargetDescriptorImpl(
				EnumSet<TargetType> targetTypes,
				ScriptTargetOutput scriptTarget) {

			this.targetTypes = targetTypes;
			this.scriptTarget = scriptTarget;
		}

		@Override
		public EnumSet<TargetType> getTargetTypes() {
			return targetTypes;
		}

		@Override
		public ScriptTargetOutput getScriptTargetOutput() {
			return scriptTarget;
		}
	}
}
