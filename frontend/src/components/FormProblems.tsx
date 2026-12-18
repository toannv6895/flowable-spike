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
              ? `Trường ${problem.variable} chưa hợp lệ`
              : 'Dữ liệu chưa hợp lệ')}
        </li>
      ))}
    </ul>
  );
}
