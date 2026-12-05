package org.hibernate.processor.ksp;

import com.google.devtools.ksp.ApiFeatures;
import com.google.devtools.ksp.KSApiFeatures;
import com.google.devtools.ksp.processing.Resolver;
import com.google.devtools.ksp.processing.SymbolProcessor;
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment;
import com.google.devtools.ksp.symbol.KSAnnotated;
import org.hibernate.processor.HibernateProcessor;

import java.util.List;
import java.util.Set;

import static org.hibernate.processor.ksp.KotlinInterop.toList;

/**
 * Runs the unmodified {@link HibernateProcessor} inside KSP: each KSP round becomes an
 * annotation processing round over the classes of the new files, and {@link #finish()}
 * becomes the final round in which the processor reports unfinished work and writes its index.
 */
final class HibernateSymbolProcessor implements SymbolProcessor {

	private final KspModel model;
	private final KspProcessingEnvironment processingEnvironment;
	private final HibernateProcessor processor = new HibernateProcessor();
	private boolean initialized;

	HibernateSymbolProcessor(SymbolProcessorEnvironment environment) {
		this.model = KspModel.fromOptions( environment.getOptions() );
		this.processingEnvironment = new KspProcessingEnvironment( environment, model );
	}

	/**
	 * Opts in to all current KSP API features: backing fields are exposed as such, which is
	 * exactly the view of Kotlin properties this processor relies on.
	 */
	@Override
	public ApiFeatures getApiFeatures() {
		return new KSApiFeatures( true, true );
	}

	@Override
	public List<KSAnnotated> process(Resolver resolver) {
		model.beginRound( resolver );
		if ( !initialized ) {
			processor.init( processingEnvironment );
			initialized = true;
		}
		processor.process( Set.of(), KspRoundEnvironment.round( model, toList( resolver.getNewFiles() ) ) );
		return List.of();
	}

	@Override
	public void finish() {
		if ( initialized ) {
			processingEnvironment.roundsFinished();
			processor.process( Set.of(), KspRoundEnvironment.last() );
		}
	}
}
