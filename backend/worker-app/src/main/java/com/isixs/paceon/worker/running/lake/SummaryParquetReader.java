package com.isixs.paceon.worker.running.lake;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.parquet.ParquetReadOptions;
import org.apache.parquet.conf.PlainParquetConfiguration;
import org.apache.parquet.example.data.Group;
import org.apache.parquet.example.data.simple.convert.GroupRecordConverter;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.io.ColumnIOFactory;
import org.apache.parquet.schema.MessageType;

final class SummaryParquetReader {
    private SummaryParquetReader() { }

    static Map<String, Object> read(byte[] bytes) throws IOException {
        try (ParquetFileReader reader = ParquetFileReader.open(new ByteArrayInputFile(bytes),
                ParquetReadOptions.builder(new PlainParquetConfiguration()).build())) {
            if (reader.getRecordCount() != 1) {
                throw new IllegalArgumentException("Expected exactly one committed summary row");
            }
            MessageType schema = reader.getFooter().getFileMetaData().getSchema();
            Group row = new ColumnIOFactory().getColumnIO(schema)
                    .getRecordReader(reader.readNextRowGroup(), new GroupRecordConverter(schema)).read();
            Map<String, Object> values = new LinkedHashMap<>();
            for (int i = 0; i < schema.getFieldCount(); i++) {
                String name = schema.getFieldName(i);
                if (row.getFieldRepetitionCount(i) == 0) {
                    values.put(name, null);
                } else {
                    if (row.getFieldRepetitionCount(i) != 1) {
                        throw new IllegalArgumentException("Repeated summary column");
                    }
                    values.put(name, switch (schema.getType(i).asPrimitiveType().getPrimitiveTypeName()) {
                        case BINARY -> row.getString(i, 0);
                        case INT64 -> row.getLong(i, 0);
                        case INT32 -> row.getInteger(i, 0);
                        case DOUBLE -> row.getDouble(i, 0);
                        default -> throw new IllegalArgumentException("Unexpected summary column type");
                    });
                }
            }
            return values;
        }
    }
}
