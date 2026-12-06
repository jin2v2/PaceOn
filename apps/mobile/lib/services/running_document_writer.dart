import 'dart:async';

import 'running_document_merge_policy.dart';
import 'running_store.dart';

class RunningDocumentWriter {
  static final _writes = Expando<Future<void>>();

  static Future<void> save(
    RunningStore store,
    Map<String, dynamic> document, {
    bool upload = false,
    bool rpeUpdate = false,
  }) {
    final done = Completer<void>();
    _writes[store] = (_writes[store] ?? Future<void>.value()).then((_) async {
      try {
        final id = document['sessionId'] as String?;
        final current = id == null ? null : await store.byId(id);
        if (current != null && document['sessionId'] != null) {
          RunningDocumentMergePolicy.mergeInto(
            document,
            current,
            upload: upload,
            rpeUpdate: rpeUpdate,
          );
        }
        await store.save(document);
        done.complete();
      } catch (error, stack) {
        done.completeError(error, stack);
      }
    });
    return done.future;
  }
}
