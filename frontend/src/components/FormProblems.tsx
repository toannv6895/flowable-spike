import { t as tr } from '../i18n';
import { FormProblem } from '../formspike/normalize';
import { problemDisplayText } from './builderLifecycle';

// Validation problems: chỉ message người dùng hiểu được, không lộ
// code/path/UUID thô (chi tiết kỹ thuật ở API response). Khi caller
// truyền onSelectProblem, mỗi vấn đề là nút chọn đúng element đích
// (gate B: publish lỗi map đúng element/field).
export function FormProblems({ problems, onSelectProblem }: {
  problems: FormProblem[];
  onSelectProblem?: (problem: FormProblem) => void;
}) {
  if (problems.length === 0) {
    return null;
  }
  return (
    <ul className="form-problems">
      {problems.map((problem, index) => {
        const text = problemDisplayText(problem)
          ?? tr('formProblems.invalidData');
        return (
          <li key={index} data-problem-path={problem.path}
            data-problem-element={problem.elementId}
            data-problem-field={problem.field}>
            {onSelectProblem ? (
              <button type="button" className="form-problem-link"
                onClick={() => onSelectProblem(problem)}>
                {text}
              </button>
            ) : text}
          </li>
        );
      })}
    </ul>
  );
}
