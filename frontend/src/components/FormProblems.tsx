import { t as tr } from '../i18n';
import { FormProblem } from '../formspike/normalize';

// Validation problems từ submit: chỉ message người dùng hiểu được,
// không lộ problemId/variable thô (chi tiết kỹ thuật ở API response).
export function FormProblems({ problems }: { problems: FormProblem[] }) {
  if (problems.length === 0) {
    return null;
  }
  return (
    <ul className="form-problems">
      {problems.map((problem, index) => (
        <li key={index}>
          {problem.description
            ?? (problem.variable
              ? tr('formProblems.fieldIsInvalid', [problem.variable])
              : tr('formProblems.invalidData'))}
        </li>
      ))}
    </ul>
  );
}
