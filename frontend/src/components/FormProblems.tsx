import { FormProblem } from '../formspike/normalize';

export function FormProblems({ problems }: { problems: FormProblem[] }) {
  if (problems.length === 0) {
    return null;
  }
  return (
    <ul style={{ margin: '8px 0', paddingLeft: 20 }}>
      {problems.map((problem, index) => (
        <li key={index}>
          <code>{problem.problemId ?? 'PROBLEM'}</code>
          {problem.variable ? <> — <code>{problem.variable}</code></> : null}
          {problem.description ? <>: {problem.description}</> : null}
        </li>
      ))}
    </ul>
  );
}
