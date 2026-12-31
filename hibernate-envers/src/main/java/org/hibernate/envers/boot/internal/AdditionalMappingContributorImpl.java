package org.hibernate.envers.boot.internal;

import org.hibernate.HibernateException;
import org.hibernate.boot.ResourceStreamLocator;
import org.hibernate.boot.model.relational.ColumnOrderingStrategyStandard;
import org.hibernate.boot.spi.AdditionalMappingContributions;
import org.hibernate.boot.spi.AdditionalMappingContributor;
import org.hibernate.boot.spi.InFlightMetadataCollector;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.boot.spi.MetadataBuildingOptions;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.RootClass;
import org.hibernate.mapping.UniqueKey;
import org.hibernate.service.ServiceRegistry;

import static org.hibernate.cfg.AvailableSettings.XML_MAPPING_ENABLED;

/**
 * @author Steve Ebersole
 */
public class AdditionalMappingContributorImpl implements AdditionalMappingContributor {
	public AdditionalMappingContributorImpl() {
		DeprecationLoggingManager.logDeprecation();
	}

	@Override
	public String getContributorName() {
		return "envers";
	}

	@Override
	public void contribute(
			AdditionalMappingContributions contributions,
			InFlightMetadataCollector metadata,
			ResourceStreamLocator resourceStreamLocator,
			MetadataBuildingContext buildingContext) {
		final MetadataBuildingOptions metadataBuildingOptions = metadata.getMetadataBuildingOptions();
		final ServiceRegistry serviceRegistry = metadataBuildingOptions.getServiceRegistry();
		final EnversService enversService = serviceRegistry.getService( EnversService.class );

		if ( !enversService.isEnabled() ) {
			// short-circuit if envers integration has been disabled.
			return;
		}

		if ( !metadataBuildingOptions.isXmlMappingEnabled() ) {
			throw new HibernateException( "Hibernate Envers currently requires XML mapping to be enabled."
					+ " Please don't disable setting `" + XML_MAPPING_ENABLED
					+ "`; alternatively disable Hibernate Envers." );
		}

		enversService.initialize( metadata, contributions::contributeBinding, contributions.getEffectiveMappingDefaults() );

		if ( metadataBuildingOptions.getColumnOrderingStrategy().getClass() == ColumnOrderingStrategyStandard.class ) {
			metadata.addSecondPass( persistentClasses -> {
				final var configurations = enversService.getEntitiesConfigurations();
				for ( var persistentClass : persistentClasses.values() ) {
					if ( persistentClass instanceof RootClass
							&& configurations.getEntityNameForVersionsEntityName( persistentClass.getEntityName() ) != null
							&& persistentClass.getIdentifier() instanceof Component identifier ) {
						final var table = persistentClass.getTable();
						final var primaryKey = table.getPrimaryKey();
						final var revisionColumns = identifier.getProperty( enversService.getConfig().getRevisionFieldName() )
								.getValue().getColumns();
						if ( primaryKey != null && primaryKey.getOrderingUniqueKey() == null
								&& primaryKey.getColumns().containsAll( revisionColumns )
								&& primaryKey.getColumns().size() > revisionColumns.size() ) {
							// Keep the entity identifier before the revision in the exported primary key.
							final var orderingKey = new UniqueKey( table );
							for ( var column : primaryKey.getColumns() ) {
								if ( !revisionColumns.contains( column ) ) {
									orderingKey.addColumn( column );
								}
							}
							for ( var column : revisionColumns ) {
								orderingKey.addColumn( column );
							}
							primaryKey.setOrderingUniqueKey( orderingKey );
						}
					}
				}
			} );
		}
	}
}
