package org.hibernate.jpa.boot.internal;

import org.hibernate.boot.model.process.internal.EnhancementCandidates;

import java.net.URL;
import java.util.List;
import java.util.Properties;

import jakarta.persistence.FetchType;
import org.hibernate.bytecode.enhance.spi.EnhancementModel;
import org.hibernate.bytecode.enhance.spi.EnhancementOptions;
import org.hibernate.bytecode.spi.BytecodeProvider;
import org.hibernate.bytecode.spi.ClassTransformer;
import org.hibernate.jpa.boot.spi.PersistenceUnitDescriptor;
import org.hibernate.jpa.internal.TransformerTracker;
import org.hibernate.jpa.internal.TransformerTracker.TransformerKey;
import org.hibernate.jpa.internal.enhance.EnhancingClassTransformerImpl;

import jakarta.persistence.PersistenceException;
import jakarta.persistence.SharedCacheMode;
import jakarta.persistence.ValidationMode;
import jakarta.persistence.spi.PersistenceUnitInfo;
import jakarta.persistence.PersistenceUnitTransactionType;

import static org.hibernate.jpa.internal.ClassTransformerLogging.CLASS_TRANSFORMER_LOGGER;

/// Wraps a JPA {@linkplain PersistenceUnitInfo} as Hibernate's {@linkplain PersistenceUnitDescriptor}
///
/// @author Steve Ebersole
public class PersistenceUnitInfoDescriptor implements PersistenceUnitDescriptor {
	private final PersistenceUnitInfo persistenceUnitInfo;
	private final boolean disableClassTransformerRegistration;
	private ClassTransformer classTransformer;

	public PersistenceUnitInfoDescriptor(PersistenceUnitInfo persistenceUnitInfo) {
		this( persistenceUnitInfo, false );
	}

	public PersistenceUnitInfoDescriptor(PersistenceUnitInfo persistenceUnitInfo, boolean disableClassTransformerRegistration) {
		EnhancementCandidates.forContainer( persistenceUnitInfo );
		this.persistenceUnitInfo = persistenceUnitInfo;
		this.disableClassTransformerRegistration = disableClassTransformerRegistration;
	}

	@Override
	public URL getPersistenceUnitRootUrl() {
		return persistenceUnitInfo.getPersistenceUnitRootUrl();
	}

	@Override
	public String getName() {
		return persistenceUnitInfo.getPersistenceUnitName();
	}

	@Override
	public Object getNonJtaDataSource() {
		return persistenceUnitInfo.getNonJtaDataSource();
	}

	@Override
	public Object getJtaDataSource() {
		return persistenceUnitInfo.getJtaDataSource();
	}

	@Override
	public String getProviderClassName() {
		return persistenceUnitInfo.getPersistenceProviderClassName();
	}

	@Override
	public PersistenceUnitTransactionType getPersistenceUnitTransactionType() {
		return persistenceUnitInfo.getTransactionType();
	}

	@Override
	public boolean isUseQuotedIdentifiers() {
		return false;
	}

	@Override
	public Properties getProperties() {
		return persistenceUnitInfo.getProperties();
	}

	@Override
	public ClassLoader getClassLoader() {
		return persistenceUnitInfo.getClassLoader();
	}

	@Override
	public ClassLoader getTempClassLoader() {
		return persistenceUnitInfo.getNewTempClassLoader();
	}

	@Override
	public boolean isExcludeUnlistedClasses() {
		return persistenceUnitInfo.excludeUnlistedClasses();
	}

	@Override
	public FetchType getDefaultToOneFetchType() {
		return persistenceUnitInfo.getDefaultToOneFetchType();
	}

	@Override
	public ValidationMode getValidationMode() {
		return persistenceUnitInfo.getValidationMode();
	}

	@Override
	public SharedCacheMode getSharedCacheMode() {
		return persistenceUnitInfo.getSharedCacheMode();
	}

	@Override
	public List<String> getManagedClassNames() {
		return persistenceUnitInfo.getManagedClassNames();
	}

	@Override
	public List<String> getAllClassNames() {
		return persistenceUnitInfo.getAllClassNames();
	}

	@Override
	public List<String> getManagedPackageDescriptors() {
		return persistenceUnitInfo.getManagedPackageDescriptors();
	}

	@Override
	public List<String> getManagedModuleDescriptors() {
		return persistenceUnitInfo.getManagedModuleDescriptors();
	}

	@Override
	public List<String> getAllPackageDescriptors() {
		return persistenceUnitInfo.getAllPackageDescriptors();
	}

	@Override
	public List<String> getAllModuleDescriptors() {
		return persistenceUnitInfo.getAllModuleDescriptors();
	}

	@Override
	public List<String> getMappingFileNames() {
		return persistenceUnitInfo.getMappingFileNames();
	}

	@Override
	public List<URL> getJarFileUrls() {
		return persistenceUnitInfo.getJarFileUrls();
	}

	@Override
	public boolean isClassTransformerRegistrationDisabled() {
		return disableClassTransformerRegistration;
	}

	/// Registers the fallback transformer when the container has not requested one directly.
	public void registerClassTransformer(java.util.Map<?, ?> settings) {
		if ( disableClassTransformerRegistration || persistenceUnitInfo.getNewTempClassLoader() == null ) {
			return;
		}
		final var transformer = org.hibernate.jpa.internal.enhance.ContainerEnhancement.createTransformer( persistenceUnitInfo, settings );
		if ( transformer != null ) {
			classTransformer = (ClassTransformer) transformer;
			persistenceUnitInfo.addTransformer( transformer );
		}
	}

	@Override
	public ClassTransformer pushClassTransformer(EnhancementModel model, EnhancementOptions options, BytecodeProvider provider) {
		if ( this.classTransformer != null ) {
			throw new PersistenceException(
					"Persistence unit ["
					+ persistenceUnitInfo.getPersistenceUnitName()
					+ "] can only have a single class transformer."
			);
		}

		final TransformerKey transformerKey = TransformerKey.from( persistenceUnitInfo );
		if ( !TransformerTracker.canSupplyTransformer( transformerKey ) ) {
			// transformer was already registered from `jakarta.persistence.spi.PersistenceProvider#getClassTransformer`
			// just skip
			if ( CLASS_TRANSFORMER_LOGGER.isTraceEnabled() ) {
				CLASS_TRANSFORMER_LOGGER.duplicateClassTransformerRequest( transformerKey.puName(), transformerKey.loaderName() );
			}
			// EARLY EXIT!!!
			return null;
		}

		// During testing, we will return a null temp class loader
		// in cases where we don't care about enhancement
		if ( persistenceUnitInfo.getNewTempClassLoader() != null ) {
			if ( CLASS_TRANSFORMER_LOGGER.isTraceEnabled() ) {
				CLASS_TRANSFORMER_LOGGER.pushingClassTransformers( getName(), String.valueOf( persistenceUnitInfo.getClassLoader() ) );
			}
			final EnhancingClassTransformerImpl classTransformer =
					new EnhancingClassTransformerImpl( model, options, provider );
			this.classTransformer = classTransformer;
			persistenceUnitInfo.addTransformer( classTransformer );
		}

		return classTransformer;
	}
}
