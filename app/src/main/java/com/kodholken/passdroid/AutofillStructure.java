package com.kodholken.passdroid;

import java.util.ArrayList;
import java.util.List;

import android.app.assist.AssistStructure;
import android.app.assist.AssistStructure.ViewNode;
import android.os.Build;
import android.util.Pair;
import android.view.View;
import android.view.ViewStructure.HtmlInfo;

import androidx.annotation.RequiresApi;

/**
 * Reads the text fields of the screen that asks to be filled from its view
 * structure, for FieldClassifier. It only reads: nothing is logged or kept.
 */
@RequiresApi(Build.VERSION_CODES.O)
public final class AutofillStructure {
    private AutofillStructure() {
    }

    /**
     * @return the visible text fields of every window, in the order of the
     *         view structure.
     */
    public static List<FieldClassifier.Field> read(AssistStructure structure) {
        List<FieldClassifier.Field> fields = new ArrayList<FieldClassifier.Field>();
        for (int i = 0; i < structure.getWindowNodeCount(); i++) {
            ViewNode root = structure.getWindowNodeAt(i).getRootViewNode();
            if (root != null) {
                read(root, null, fields);
            }
        }
        return fields;
    }

    private static void read(ViewNode node, String webDomain,
                             List<FieldClassifier.Field> fields) {
        // The children of a hidden view are hidden too
        if (node.getVisibility() != View.VISIBLE) {
            return;
        }

        // The web domain is set on the root of the web content, e.g. of a
        // WebView, and holds for the fields inside it
        if (node.getWebDomain() != null) {
            webDomain = node.getWebDomain();
        }

        if (node.getAutofillType() == View.AUTOFILL_TYPE_TEXT &&
            node.getAutofillId() != null) {
            fields.add(toField(node, webDomain));
        }

        for (int i = 0; i < node.getChildCount(); i++) {
            read(node.getChildAt(i), webDomain, fields);
        }
    }

    private static FieldClassifier.Field toField(ViewNode node, String webDomain) {
        String tag = null;
        String type = null;
        String autocomplete = null;
        String htmlId = null;
        HtmlInfo html = node.getHtmlInfo();
        if (html != null) {
            tag = html.getTag();
            List<Pair<String, String>> attributes = html.getAttributes();
            if (attributes != null) {
                for (Pair<String, String> attribute : attributes) {
                    if (attribute.first == null) {
                        continue;
                    }
                    switch (attribute.first) {
                    case "type":
                        type = attribute.second;
                        break;
                    case "autocomplete":
                        autocomplete = attribute.second;
                        break;
                    case "id":
                        htmlId = attribute.second;
                        break;
                    case "name":
                        if (htmlId == null) {
                            htmlId = attribute.second;
                        }
                        break;
                    default:
                        break;
                    }
                }
            }
        }

        String idEntry = node.getIdEntry() != null ? node.getIdEntry() : htmlId;
        CharSequence hint = node.getHint();
        return new FieldClassifier.Field(node.getAutofillId(),
                                         node.getAutofillHints(),
                                         node.getInputType(), tag, type,
                                         autocomplete, idEntry,
                                         hint != null ? hint.toString() : null,
                                         webDomain);
    }
}
