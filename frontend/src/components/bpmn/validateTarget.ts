/**
 * Which pair of (content, xml) the Validate button must check so its
 * verdict always matches Deploy (§7.1 validate ⇔ deployable).
 *
 * Deploy operates on the stored definition, saving first only when
 * the editor is dirty, the model was never saved, or the stored
 * definition has no XML. Validate must mirror that exactly:
 * - clean + saved + stored XML present → validate the stored pair
 *   (empty payload; the server fills it from the stored definition).
 *   Regenerating XML from the graph here would hide a stored
 *   content/XML divergence and report "valid" for a model Deploy
 *   then blocks with 422 (bpmn-regression-ui-2).
 * - otherwise → validate the current graph with the XML generated
 *   from it, which is exactly what the save inside Deploy stores.
 */
export function bpmnValidateUsesStored(state: {
  dirty: boolean;
  version: number | null;
  definitionHasXml: boolean;
}): boolean {
  return !state.dirty && state.version != null && state.definitionHasXml;
}
