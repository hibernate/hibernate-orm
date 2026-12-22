package org.hibernate.tool.schema.internal.exec;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URL;

import org.hibernate.tool.schema.spi.SchemaManagementException;

import static org.hibernate.tool.schema.internal.SchemaScriptLogging.SCHEMA_SCRIPT_LOGGER;


/**
 * ScriptSourceInput implementation for File references.
 *
 * @author Steve Ebersole
 */
public class ScriptSourceInputFromFile extends AbstractScriptSourceInput {
	private final File file;
	private final String charsetName;

	/**
	 * Constructs a ScriptSourceInputFromFile
	 *
	 * @param file The file to read from
	 * @param charsetName The charset name
	 */
	public ScriptSourceInputFromFile(File file, String charsetName) {
		this.file = file;
		this.charsetName = charsetName;
	}

	@Override
	public String getScriptDescription() {
		return file.getAbsolutePath();
	}

	@Override
	protected Reader prepareReader() {
		return toReader( file, charsetName );
	}

	private static Reader toReader(File file, String charsetName) {
		if ( ! file.exists() ) {
			SCHEMA_SCRIPT_LOGGER.scriptSourceFileNotFound( file );
			return new Reader() {
				@Override
				public int read(char[] cbuf, int off, int len) {
					return -1;
				}

				@Override
				public void close() {
				}
			};
		}

		try {
			final var fileInputStream = new FileInputStream( file );
			try {
				return charsetName != null
						? new InputStreamReader( fileInputStream, charsetName )
						: new InputStreamReader( fileInputStream );
			}
			catch (IOException e) {
				try {
					fileInputStream.close();
				}
				catch (IOException closeError) {
					e.addSuppressed( closeError );
				}
				throw e;
			}
		}
		catch (IOException e) {
			throw new SchemaManagementException(
					"Unable to open specified script target file [" + file + "] for reading",
					e
			);
		}
	}

	@Override
	protected void releaseReader(Reader reader) {
		try {
			reader.close();
		}
		catch (IOException e) {
			SCHEMA_SCRIPT_LOGGER.unableToCloseScriptReader( e );
		}
	}

	@Override
	public boolean containsScript(URL url) {
		return file.getAbsolutePath().equals( url.getPath() );
	}

	@Override
	public String toString() {
		return "ScriptSourceInputFromFile(" + file.getAbsolutePath() + ")";
	}
}
